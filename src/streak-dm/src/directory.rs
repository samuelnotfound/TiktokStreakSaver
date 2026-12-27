//! Read-only account and private-streak discovery. No send or restore requests.
use super::{handle, pair, valid_handle, Chat, Inbox, Result};
use crate::activity::{Streak, Streaks};
use reqwest::Client;
use serde_json::{json, Value};
use std::collections::{HashMap, HashSet};
use std::time::Duration;

fn live_pairs<'a>(
    me: i64,
    chats: &[Chat],
    stats: &'a Streaks,
    now: i64,
) -> (Vec<(i64, &'a Streak)>, usize) {
    let peers: HashMap<_, _> = chats
        .iter()
        .filter_map(|c| {
            let ids = pair(c)?;
            if !ids.contains(&me) {
                return None;
            }
            let peer = ids.into_iter().find(|id| *id != me)?;
            Some((c.conversation_id.as_str(), peer))
        })
        .collect();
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
        let Some(&peer) = peers.get(s.chat.as_str()) else {
            skipped += 1;
            continue;
        };
        if rows.insert(peer, s).is_some() {
            conflicts.insert(peer);
        }
    }
    rows.retain(|id, _| !conflicts.contains(id));
    let mut rows: Vec<_> = rows.into_iter().collect();
    rows.sort_by_key(|(_, s)| std::cmp::Reverse(s.days));
    (rows, skipped + conflicts.len())
}

fn profile(html: &str, id: i64, username: &str) -> Option<(String, String)> {
    let Some((_, after)) = html.split_once("id=\"__UNIVERSAL_DATA_FOR_REHYDRATION__\"") else {
        // A public shell can lack the nickname. The canonical handle came from the ID redirect.
        return Some(Default::default());
    };
    let data = after.split_once('>')?.1.split_once("</script>")?.0;
    let doc: Value = serde_json::from_str(data).ok()?;
    let user = doc.pointer("/__DEFAULT_SCOPE__/webapp.user-detail/userInfo/user")?;
    if user["id"].as_str()? != id.to_string()
        || !user["uniqueId"].as_str()?.eq_ignore_ascii_case(username)
    {
        return None;
    }
    let name = user["nickname"]
        .as_str()
        .unwrap_or("")
        .trim()
        .chars()
        .take(128)
        .collect();
    let photo = ["avatarLarger", "avatarMedium", "avatarThumb", "avatarUrl"]
        .iter()
        .filter_map(|key| user[*key].as_str())
        .find(|v| v.starts_with("https://") && v.len() <= 4096)
        .unwrap_or("");
    Some((name, photo.to_owned()))
}

async fn read_profile(client: Client, id: i64) -> Option<(String, String, String)> {
    let username = handle(client.clone(), id).await?;
    if !valid_handle(&username) {
        return None;
    }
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
    let (name, avatar) = profile(std::str::from_utf8(&html).ok()?, id, &username)?;
    Some((username, name, avatar))
}

impl Inbox {
    pub async fn directory(&self) -> Result<String> {
        let me = self.owner.ok_or("account")?;
        let now = super::now() / 1000;
        let (rows, mut skipped) = self
            .stats
            .as_ref()
            .map(|s| live_pairs(me, &self.chats, s, now))
            .unwrap_or_default();
        let mut friends = Vec::new();
        let mut account = Value::Null;
        let mut ids = vec![me];
        ids.extend(rows.iter().map(|(id, _)| *id));
        let mut profiles = HashMap::new();
        let deadline = tokio::time::Instant::now() + Duration::from_secs(32);
        for batch in ids.chunks(4) {
            if tokio::time::Instant::now() >= deadline {
                break;
            }
            let mut tasks = tokio::task::JoinSet::new();
            for &id in batch {
                let client = self.http.clone();
                tasks.spawn(async move {
                    (
                        id,
                        tokio::time::timeout_at(deadline, read_profile(client, id))
                            .await
                            .ok()
                            .flatten(),
                    )
                });
            }
            while let Some(completed) = tasks.join_next().await {
                if let Ok((id, Some((username, name, photo)))) = completed {
                    if id == me {
                        account = json!({"id":id.to_string(),"username":username,"name":name,"avatar":photo});
                    } else {
                        profiles.insert(id, (username, name));
                    }
                }
            }
        }
        let mut counts = HashMap::new();
        for (username, _) in profiles.values() {
            *counts.entry(username.to_ascii_lowercase()).or_insert(0) += 1;
        }
        for (id, s) in rows {
            let Some((username, name)) = profiles.remove(&id) else {
                skipped += 1;
                continue;
            };
            if counts[&username.to_ascii_lowercase()] != 1 {
                skipped += 1;
                continue;
            }
            friends.push(json!({"id":id.to_string(),"username":username,"name":name,
                "days":s.days,"active":s.active_before,"end":s.end_at,"until":s.restore_until,"chat":s.chat}));
        }
        Ok(json!({"account":account,"available":self.stats.is_some(),"friends":friends,"skipped":skipped}).to_string())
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
    fn includes_only_verified_bright_and_fading_private_chats() {
        let chats: Vec<_> = ["0:1:9:1", "0:1:2:9", "0:1:3:9", "0:1:1:4", "0:1:9:5"]
            .iter()
            .map(|chat| Chat {
                conversation_type: 1,
                conversation_id: chat.to_string(),
                ..Default::default()
            })
            .collect();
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
        let (rows, skipped) = live_pairs(9, &chats, &stats, 100);
        assert_eq!(
            rows.iter().map(|(id, _)| *id).collect::<HashSet<_>>(),
            HashSet::from([1, 2])
        );
        assert_eq!(skipped, 1);
        stats.records.push(stats.records[0].clone());
        let (rows, skipped) = live_pairs(9, &chats, &stats, 100);
        assert_eq!(rows.len(), 1);
        assert_eq!(rows[0].0, 2);
        assert_eq!(skipped, 2);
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
