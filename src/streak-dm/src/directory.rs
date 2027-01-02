//! Read-only account and private-streak discovery. No send or restore requests.
use super::{handle, private_ids, Chat, Inbox, Result};
use crate::activity::{Streak, Streaks};
use reqwest::Client;
use serde_json::{json, Value};
use std::collections::{HashMap, HashSet};
use std::time::Duration;

fn live_pairs(me: i64, stats: &Streaks, now: i64) -> (Vec<(i64, &Streak)>, usize) {
    // The authenticated streak list covers private chats outside the current inbox page.
    let mut rows = HashMap::new();
    let mut skipped = 0;
    let mut conflicts = HashSet::new();
    for s in &stats.records {
        if s.kind != 1
            || s.days < 3
            || s.end_at <= now
            || s.active_before <= 0
            || s.active_before > s.end_at
        {
            continue;
        }
        let Some(peer) = private_ids(&s.chat)
            .filter(|pair| pair.contains(&me))
            .and_then(|pair| pair.into_iter().find(|id| *id != me))
        else {
            skipped += 1;
            continue;
        };
        if rows.insert(peer, s).is_some_and(|old| old != s) {
            conflicts.insert(peer);
        }
    }
    rows.retain(|id, _| !conflicts.contains(id));
    let mut rows: Vec<_> = rows.into_iter().collect();
    rows.sort_by_key(|(_, s)| std::cmp::Reverse(s.days));
    (rows, skipped + conflicts.len())
}

fn user_data(html: &str, username: &str) -> Option<Value> {
    for marker in ["__UNIVERSAL_DATA_FOR_REHYDRATION__", "SIGI_STATE"] {
        let Some((_, after)) = html.split_once(&format!("id=\"{marker}\"")) else {
            continue;
        };
        let Some((_, body)) = after.split_once('>') else {
            continue;
        };
        let Some((data, _)) = body.split_once("</script>") else {
            continue;
        };
        let Ok(doc) = serde_json::from_str::<Value>(data) else {
            continue;
        };
        if let Some(user) = doc
            .pointer("/__DEFAULT_SCOPE__/webapp.user-detail/userInfo/user")
            .filter(|v| v.is_object())
            .or_else(|| {
                doc.pointer("/UserModule/users")?
                    .as_object()?
                    .iter()
                    .find(|(key, _)| key.eq_ignore_ascii_case(username))
                    .map(|(_, v)| v)
            })
        {
            return Some(user.clone());
        }
    }
    None
}

fn public_id(user: &Value, expected: &str) -> Option<i64> {
    let handle = user["uniqueId"]
        .as_str()
        .or_else(|| user["unique_id"].as_str())?;
    let id = user["id"]
        .as_i64()
        .or_else(|| user["id"].as_str()?.parse().ok())?;
    (id > 0 && handle.eq_ignore_ascii_case(expected)).then_some(id)
}

fn profile(html: &str, id: i64, username: &str) -> Option<(String, String)> {
    let user = user_data(html, username);
    let Some(user) = user else {
        return Some(Default::default());
    };
    let uid = user["id"]
        .as_str()
        .map(str::to_owned)
        .or_else(|| user["id"].as_i64().map(|n| n.to_string()));
    let handle = user["uniqueId"]
        .as_str()
        .or_else(|| user["unique_id"].as_str());
    if uid.as_ref().is_some_and(|v| v != &id.to_string())
        || handle.is_some_and(|h| !h.eq_ignore_ascii_case(username))
    {
        return None;
    }
    if uid.is_none() || handle.is_none() {
        return Some(Default::default());
    }
    Some(profile_fields(&user))
}

fn profile_fields(user: &Value) -> (String, String) {
    let name = user["nickname"]
        .as_str()
        .unwrap_or("")
        .trim()
        .chars()
        .take(128)
        .collect();
    // The compact variants are sufficient for a friend row. Some responses wrap
    // CDN links in a URL list rather than returning a single string.
    let photo = [
        "avatarMedium",
        "avatarThumb",
        "avatarLarger",
        "avatarUrl",
        "avatar_medium",
        "avatar_thumb",
        "avatar_larger",
    ]
    .iter()
    .find_map(|key| {
        let field = &user[*key];
        let urls = field["url_list"]
            .as_array()
            .or_else(|| field["urlList"].as_array());
        field
            .as_str()
            .into_iter()
            .chain(urls.into_iter().flatten().filter_map(Value::as_str))
            .find(|v| v.starts_with("https://") && v.len() <= 4096)
    })
    .unwrap_or("");
    (name, photo.to_owned())
}

async fn details(client: Client, username: &str) -> Option<String> {
    // Public requests have no cookies. Redirects are disabled on this client.
    let mut response = client
        .get(format!("https://www.tiktok.com/@{username}"))
        .timeout(Duration::from_secs(6))
        .send()
        .await
        .ok()?;
    if !response.status().is_success() {
        return None;
    }
    let mut html = Vec::new();
    while let Some(chunk) = response.chunk().await.ok()? {
        if html.len() + chunk.len() > 4 * 1024 * 1024 {
            return None;
        }
        html.extend_from_slice(&chunk);
    }
    String::from_utf8(html).ok()
}

// A slow username used to consume the entire budget before any photos were fetched.
// Resolve IDs and display details in separate, bounded pools sharing the same deadline.
async fn lookup(
    client: Client,
    ids: Vec<i64>,
    until: tokio::time::Instant,
) -> HashMap<i64, Option<(String, String, String)>> {
    use tokio::{sync::Semaphore, task::JoinSet, time::timeout_at};
    let mut results = HashMap::new();
    let mut photos = JoinSet::new();
    let slots = std::sync::Arc::new(Semaphore::new(4));
    let mut pending = ids;
    for _ in 0..2 {
        let mut names = JoinSet::new();
        let mut retry = Vec::new();
        let mut queue = pending.into_iter();
        loop {
            while names.len() < 4 && tokio::time::Instant::now() < until {
                let Some(id) = queue.next() else { break };
                let http = client.clone();
                names.spawn(async move {
                    let name = tokio::time::timeout(Duration::from_secs(5), handle(http, id))
                        .await
                        .ok()
                        .flatten();
                    (id, name)
                });
            }
            let Ok(Some(task)) = timeout_at(until, names.join_next()).await else {
                break;
            };
            let Ok((id, name)) = task else { continue };
            let Some(h) = name else {
                retry.push(id);
                continue;
            };
            results.insert(id, Some((h.clone(), String::new(), String::new())));
            let http = client.clone();
            let slots = slots.clone();
            photos.spawn(async move {
                let _slot = slots.acquire_owned().await.ok()?;
                let html = details(http, &h).await?;
                let data = profile(&html, id, &h).map(|(name, photo)| (h, name, photo));
                Some((id, data))
            });
        }
        if retry.is_empty() || tokio::time::Instant::now() >= until {
            break;
        }
        pending = retry;
    }
    while let Ok(Some(task)) = timeout_at(until, photos.join_next()).await {
        if let Ok(Some((id, profile))) = task {
            results.insert(id, profile);
        }
    }
    results
}

// The old Android check matched previously verified IDs directly against
// exactly one valid private pair. Display only. No guessed owner or recipient.
fn saved_counts(stats: &Streaks, saved: &HashSet<i64>, now: i64) -> Vec<Value> {
    let mut by_id = HashMap::new();
    for row in &stats.records {
        if row.kind != 1 {
            continue;
        }
        let Some(pair) = private_ids(&row.chat) else {
            continue;
        };
        for id in pair {
            if saved.contains(&id) {
                by_id
                    .entry(id)
                    .and_modify(|r| *r = None)
                    .or_insert(Some(row));
            }
        }
    }
    by_id
        .into_iter()
        .filter_map(|(id, row)| {
            let s = row?;
            if s.days < 3
                || s.end_at <= 0
                || (s.end_at > now && (s.active_before <= 0 || s.active_before > s.end_at))
            {
                return None;
            }
            Some(json!({"id": id.to_string(), "username": "", "name": "",
            "days":s.days, "active":s.active_before, "end":s.end_at,
            "until":s.restore_until, "remaining":s.remaining}))
        })
        .collect()
}

impl Inbox {
    async fn fetch_streaks(&mut self) -> Result<()> {
        if self.stats.is_none() {
            self.stats = self.streaks().await;
            if self.stats.is_none() {
                tokio::time::sleep(Duration::from_millis(500)).await;
                self.stats = self.streaks().await;
            }
        }
        self.stats.as_ref().map(|_| ()).ok_or("incomplete")
    }

    // Names and photos are optional. Never link a different handle from a redirect.
    pub(crate) async fn friend_profile(
        &mut self,
        username: &str,
        inbox_fallback: bool,
    ) -> Result<String> {
        if !super::valid_handle(username) {
            return Err("username");
        }
        let user = details(self.http.clone(), username)
            .await
            .and_then(|html| user_data(&html, username));
        let (id, name, avatar) = if let Some(user) = user.as_ref().filter(|u| u.get("id").is_some())
        {
            let id = public_id(user, username).ok_or("account")?;
            let (name, avatar) = profile_fields(user);
            (id.to_string(), name, avatar)
        } else if inbox_fallback {
            self.load().await?;
            let (_, id, resolved) = self.resolve(username, "", false).await?;
            if !resolved.eq_ignore_ascii_case(username) {
                return Err("account");
            }
            (id, String::new(), String::new())
        } else {
            return Err("unavailable");
        };
        Ok(json!({"id":id,"username":username,"name":name,"avatar":avatar}).to_string())
    }

    pub async fn counts(&mut self, ids: &str) -> Result<String> {
        let saved: HashSet<i64> = ids.split(',').filter_map(|id| id.parse().ok()).collect();
        if saved.is_empty() {
            return Ok("[]".into());
        }
        self.fetch_streaks().await?;
        let rows = saved_counts(
            self.stats.as_ref().ok_or("incomplete")?,
            &saved,
            super::now() / 1000,
        );
        serde_json::to_string(&rows).map_err(|_| "incomplete")
    }

    // Import does not require a complete inbox whenever the streak list
    // contains enough distinct private pairs to establish the owner.
    pub async fn discover(&mut self) -> Result<String> {
        self.fetch_streaks().await?;
        let chats: Vec<_> = self
            .stats
            .as_ref()
            .ok_or("incomplete")?
            .records
            .iter()
            .filter(|s| s.kind == 1)
            .map(|r| Chat {
                conversation_id: r.chat.clone(),
                conversation_type: 1,
                ..Default::default()
            })
            .collect();
        let me = if let Some(me) = super::owner(&chats) {
            me
        } else {
            self.load().await?;
            self.owner.ok_or("account")?
        };
        let (rows, mut skipped) = live_pairs(
            me,
            self.stats.as_ref().ok_or("incomplete")?,
            super::now() / 1000,
        );
        let mut friends = Vec::new();
        let ids = std::iter::once(me)
            .chain(rows.iter().map(|(id, _)| *id))
            .collect();
        let mut profiles = lookup(
            self.http.clone(),
            ids,
            tokio::time::Instant::now() + Duration::from_secs(30),
        )
        .await;
        let account=profiles.remove(&me).flatten().map(|(username,name,avatar)|json!({"id":me.to_string(),"username":username,"name":name,"avatar":avatar}));
        let mut missing = Vec::new();
        let mut counts = HashMap::new();
        for (username, _, _) in profiles.values().flatten() {
            *counts.entry(username.to_ascii_lowercase()).or_insert(0) += 1;
        }
        for (id, s) in rows {
            let profile = profiles.remove(&id);
            let reason = if profile.is_none() {
                "username"
            } else {
                "conflict"
            };
            let value = profile
                .flatten()
                .filter(|(h, _, _)| counts[&h.to_ascii_lowercase()] == 1);
            let data = |username: String, name: String, avatar: String| {
                json!({"id":id.to_string(),"username":username,"name":name,"avatar":avatar,
                "days":s.days,"active":s.active_before,"end":s.end_at,"until":s.restore_until,"chat":s.chat,"remaining":s.remaining})
            };
            if let Some((h, n, p)) = value {
                self.handles.insert(id, h.clone());
                friends.push(data(h, n, p));
            } else {
                let mut record = data(String::new(), String::new(), String::new());
                record["reason"] = json!(reason);
                missing.push(record);
                skipped += 1;
            }
        }
        Ok(json!({"account":account,"available":true,"friends":friends,"missing":missing,"skipped":skipped}).to_string())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn row(chat: &str, active: i64, end: i64) -> Streak {
        Streak {
            kind: 1,
            chat: chat.to_owned(),
            days: 23,
            active_before: active,
            end_at: end,
            ..Default::default()
        }
    }
    #[test]
    fn saved_ids_do_not_depend_on_names_or_inbox_coverage() {
        let mut stats = Streaks {
            records: vec![
                row("0:1:9:10", 110, 150),
                row("0:1:11:9", 80, 150),
                row("0:1:9:12", 70, 90),
                row("0:1:13:9", 90, 150),
            ],
        };
        let saved = HashSet::from([10, 11, 12, 13, 99]);
        let got = saved_counts(&stats, &saved, 100);
        assert_eq!(got.len(), 4);
        assert!(got.iter().all(|v| v["days"] == 23 && v["username"] == ""));
        stats.records.push(row("0:1:9:10", 105, 155));
        assert_eq!(saved_counts(&stats, &saved, 100).len(), 3);
        stats.records.truncate(1);
        assert_eq!(saved_counts(&stats, &saved, 100)[0]["id"], "10");
    }
    #[test]
    fn includes_only_verified_bright_and_fading_private_chats() {
        let mut stats = Streaks {
            records: vec![
                row("0:1:9:1", 101, 200),
                row("0:1:2:9", 99, 200),
                row("0:1:3:9", 99, 100),
                row("0:1:1:4", 105, 200),
                row("0:1:9:5", 0, 200),
                Streak {
                    kind: 2,
                    ..row("0:1:9:1", 110, 200)
                },
            ],
        };
        let (rows, skipped) = live_pairs(9, &stats, 100);
        assert_eq!(
            rows.iter().map(|(id, _)| *id).collect::<HashSet<_>>(),
            HashSet::from([1, 2])
        );
        assert_eq!(skipped, 1);
        stats.records.push(row("0:1:9:1", 102, 200));
        let (rows, skipped) = live_pairs(9, &stats, 100);
        assert_eq!(rows.len(), 1);
        assert_eq!(rows[0].0, 2);
        assert_eq!(skipped, 2);
    }
    #[test]
    fn four_missing_inbox_rows_do_not_hide_four_streaks() {
        let stats = Streaks {
            records: (1..=4)
                .map(|id| row(&format!("0:1:9:{id}"), 150, 200))
                .collect(),
        };
        let (rows, skipped) = live_pairs(9, &stats, 100);
        assert_eq!((rows.len(), skipped), (4, 0));
        assert_eq!(profile("", 1, "test"), Some(Default::default()));
        assert!(private_ids("0:1:9:09").is_none());
    }
    #[test]
    fn profiles_support_alternate_payloads_but_require_exact_identity() {
        let html = r#"<script id="SIGI_STATE">{"UserModule":{"users":{"River":{"id":"9007199254740993","uniqueId":"river","nickname":"A","avatarThumb":"https://example.test/a"}}}}</script>"#;
        let data = user_data(html, "RIVER").unwrap();
        assert_eq!(public_id(&data, "river"), Some(9007199254740993));
        assert_eq!(public_id(&data, "other"), None);
        assert_eq!(
            public_id(&json!({"id":0,"uniqueId":"river"}), "river"),
            None
        );
        assert_eq!(
            profile_fields(&data),
            ("A".into(), "https://example.test/a".into())
        );
        assert_eq!(user_data(html, "other"), None);
    }

    #[test]
    fn photo_variants_prefer_compact_images_and_skip_invalid_urls() {
        let user = json!({"avatarMedium":"https://example.test/medium", "avatarLarger":"https://example.test/large"});
        assert_eq!(profile_fields(&user).1, "https://example.test/medium");
        let nested =
            json!({"avatar_thumb":{"url_list":["", "http://bad", "https://example.test/small"]}});
        assert_eq!(profile_fields(&nested).1, "https://example.test/small");
        assert!(profile_fields(&json!({})).1.is_empty());
    }

    #[test]
    fn name_and_avatar_require_matching_id_and_handle() {
        let html = r#"<script id="__UNIVERSAL_DATA_FOR_REHYDRATION__">{"__DEFAULT_SCOPE__":{"webapp.user-detail":{"userInfo":{"user":{"id":"22","uniqueId":"friend","nickname":"Sunny","avatarMedium":"https://example.test/av"}}}}}</script>"#;
        assert_eq!(
            profile(html, 22, "friend").unwrap(),
            ("Sunny".to_string(), "https://example.test/av".to_string())
        );
        assert!(profile(html, 23, "friend").is_none());
        assert!(profile(html, 22, "other").is_none());
    }
}
