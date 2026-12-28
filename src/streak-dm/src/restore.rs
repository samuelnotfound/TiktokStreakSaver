use super::{now, private_ids, Chat, Inbox, Result};
use crate::activity::{Streak, Streaks};
use reqwest::header;
use std::time::Duration;

fn eligible<'a>(rows: &'a Streaks, chat: &Chat, end: i64, time: i64) -> Option<&'a Streak> {
    let mut found = rows
        .records
        .iter()
        .filter(|s| s.kind == 1 && super::same_chat(&s.chat, &chat.conversation_id));
    let row = found.next()?;
    (chat.conversation_type == 1
        && chat.is_participant
        && found.next().is_none()
        && row.days >= 3
        && row.end_at == end
        && end > 0
        && end <= time
        && row.restore_until > time
        && row.remaining? > 0)
        .then_some(row)
}
impl Inbox {
    pub async fn restore(&mut self, c: Chat, peer: i64, end: i64) -> Result<String> {
        let me = self.owner.ok_or("account")?;
        let ids = private_ids(&c.conversation_id).ok_or("account")?;
        if peer == me || !ids.contains(&me) || !ids.contains(&peer) {
            return Err("account");
        }
        let s = eligible(
            self.stats.as_ref().ok_or("incomplete")?,
            &c,
            end,
            now() / 1000,
        )
        .ok_or("ineligible")?
        .clone();
        let header = self.mobile_cookie().ok_or("login")?;
        let base = "https://api-va.tiktokv.com/tiktok/v1/im/streaks";
        let resp = self
            .http
            .get(format!("{base}/info"))
            .header(header::COOKIE, header.clone())
            .query(&[
                ("peer_user_id", peer.to_string()),
                ("conversation_id", s.chat.clone()),
                ("conversation_type", "1".into()),
                ("scene", "pet_chat_page".into()),
            ])
            .send()
            .await
            .map_err(|_| "network")?;
        if !success(resp).await {
            return Err("ineligible");
        }
        let latest = self.streaks().await.ok_or("incomplete")?;
        let live = eligible(&latest, &c, end, now() / 1000).ok_or("ineligible")?;
        if live.days != s.days || live.chat != s.chat {
            return Err("ineligible");
        }
        let resp = self
            .http
            .post(format!("{base}/restore"))
            .header(header::COOKIE, header)
            .form(&[("peer_user_id", peer.to_string())])
            .send()
            .await
            .map_err(|_| "unconfirmed")?;
        if !success(resp).await {
            return Err("unconfirmed");
        }
        for _ in 0..4 {
            tokio::time::sleep(Duration::from_millis(1200)).await;
            if let Some(rows) = self.streaks().await {
                if rows.records.iter().any(|r| {
                    r.kind == 1 && r.chat == s.chat && r.days >= s.days && r.end_at > now() / 1000
                }) {
                    self.stats = Some(rows);
                    return Ok("ok".into());
                }
            }
        }
        Err("unconfirmed")
    }
}
async fn success(mut response: reqwest::Response) -> bool {
    if !response.status().is_success() {
        return false;
    }
    let mut data = Vec::new();
    while let Ok(Some(chunk)) = response.chunk().await {
        if data.len() + chunk.len() > 262144 {
            return false;
        }
        data.extend_from_slice(&chunk);
    }
    serde_json::from_slice::<serde_json::Value>(&data)
        .ok()
        .and_then(|v| v["status_code"].as_i64())
        == Some(0)
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn requires_current_unique_direct_streak_with_quota() {
        let mut chat = Chat {
            conversation_type: 1,
            is_participant: true,
            conversation_id: "0:1:1:2".into(),
            ..Default::default()
        };
        let mut rows = Streaks {
            records: vec![Streak {
                chat: chat.conversation_id.clone(),
                kind: 1,
                days: 10,
                end_at: 100,
                restore_until: 130,
                remaining: Some(1),
                ..Default::default()
            }],
        };
        assert!(eligible(&rows, &chat, 100, 110).is_some());
        for (end, now) in [(100, 99), (100, 130), (99, 110)] {
            assert!(eligible(&rows, &chat, end, now).is_none())
        }
        chat.conversation_type = 2;
        assert!(eligible(&rows, &chat, 100, 110).is_none());
        chat.conversation_type = 1;
        for value in [Some(0), None] {
            rows.records[0].remaining = value;
            assert!(eligible(&rows, &chat, 100, 110).is_none())
        }
        rows.records[0].remaining = Some(1);
        rows.records.push(rows.records[0].clone());
        assert!(eligible(&rows, &chat, 100, 110).is_none());
    }
}
