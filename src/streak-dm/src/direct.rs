//! Reuse a verified private conversation across runs in the same login.
use super::{now, pair, same_chat, valid_handle, Chat, Inbox, MessageBody, Result};
use ring::hmac;
use std::{fmt::Write, time::Duration};

impl Inbox {
    // Keep the proof local. A different login or a changed peer invalidates it.
    // Neither the login cookie nor a reusable TikTok ticket goes into Friends.
    fn chat_key(&self) -> Option<hmac::Key> {
        Some(hmac::Key::new(
            hmac::HMAC_SHA256,
            self.mobile_cookie()?.as_bytes(),
        ))
    }

    pub(crate) fn saved_dm(&self, chat: &Chat, peer: &str) -> Option<String> {
        let me = self.owner?;
        let other = peer.parse::<i64>().ok()?;
        let ids = pair(chat)?;
        if !chat.is_participant
            || chat.conversation_short_id <= 0
            || chat.inbox_type < 0
            || me == other
            || !ids.contains(&me)
            || !ids.contains(&other)
        {
            return None;
        }
        let mut data = format!(
            "dm1,{peer},{},{},{}",
            chat.conversation_id, chat.conversation_short_id, chat.inbox_type
        );
        let proof = hmac::sign(&self.chat_key()?, data.as_bytes());
        data.push(',');
        for byte in proof.as_ref() {
            write!(&mut data, "{byte:02x}").ok()?;
        }
        Some(data)
    }

    fn saved_chat(&self, peer: i64, saved: &str) -> Option<(i64, Chat)> {
        let (data, signature) = saved.rsplit_once(',')?;
        if data.len() > 128 || signature.len() != 64 || !signature.is_ascii() {
            return None;
        }
        let mut tag = [0; 32];
        for (index, byte) in tag.iter_mut().enumerate() {
            *byte = u8::from_str_radix(&signature[2 * index..2 * index + 2], 16).ok()?;
        }
        hmac::verify(&self.chat_key()?, data.as_bytes(), &tag).ok()?;
        let mut fields = data.split(',');
        if fields.next()? != "dm1" || fields.next()?.parse::<i64>().ok()? != peer {
            return None;
        }
        let chat = Chat {
            conversation_id: fields.next()?.into(),
            conversation_short_id: fields.next()?.parse().ok()?,
            inbox_type: fields.next()?.parse().ok()?,
            conversation_type: 1,
            // Only a fresh inbox row can establish membership for a restore.
            ..Default::default()
        };
        let ids = pair(&chat)?;
        if !ids.contains(&peer) || chat.conversation_short_id <= 0 || chat.inbox_type < 0 {
            return None;
        }
        Some((ids.into_iter().find(|id| *id != peer)?, chat))
    }

    // An address is only a lookup hint. Require fresh server messages from
    // this exact conversation before returning activity or preparing a send.
    pub(crate) async fn direct_dm(
        &mut self,
        name: &str,
        pin: &str,
        saved: &str,
        midnight: i64,
        read_only: bool,
    ) -> Result<Option<(Chat, Vec<MessageBody>, String, bool)>> {
        let Some(peer) = pin
            .parse::<i64>()
            .ok()
            .filter(|&id| id > 0 && valid_handle(name))
        else {
            return Ok(None);
        };
        let Some((me, chat)) = self.saved_chat(peer, saved) else {
            return Ok(None);
        };
        if self.owner.is_some_and(|owner| owner != me) {
            return Err("account");
        }
        // A live inbox row takes precedence, including a membership denial.
        if self
            .chats
            .iter()
            .any(|c| same_chat(&c.conversation_id, &chat.conversation_id))
        {
            return Ok(None);
        }
        if self.stats.is_none() && self.owner.is_none() {
            self.stats = self.streaks().await;
        }
        if let Some(stats) = &self.stats {
            for record in stats.records.iter().filter(|r| r.kind == 1) {
                if super::private_ids(&record.chat).is_some_and(|ids| !ids.contains(&me)) {
                    return Ok(None);
                }
                if !read_only
                    && same_chat(&record.chat, &chat.conversation_id)
                    && record.end_at <= now() / 1000
                    && record.restore_until > now() / 1000
                    && record.remaining.unwrap_or(0) > 0
                {
                    return Ok(None);
                }
            }
        }
        let history = tokio::time::timeout(
            Duration::from_secs(12),
            self.history(&chat, midnight, read_only, Some(me)),
        )
        .await;
        let (mut rows, complete) = match history {
            Ok(Ok(history)) => history,
            Ok(Err(e @ ("login" | "rejected"))) => return Err(e),
            _ => return Ok(None),
        };
        if !rows.iter().any(|m| {
            m.server_message_id > 0
                && m.status == 0
                && m.create_time > 0
                && (1..1000).contains(&m.message_type)
        }) {
            return Ok(None);
        }
        if rows.iter().any(|m| {
            m.conversation_id != chat.conversation_id
                || m.conversation_type != 1
                || ((1..1000).contains(&m.message_type) && m.sender != me && m.sender != peer)
        }) {
            // A stale lookup hint is not an account change. For display only,
            // discard this response and resolve the pinned ID from the inbox.
            if read_only {
                return Ok(None);
            }
            return Err("account");
        }
        if rows
            .iter()
            .any(|m| m.conversation_short_id != chat.conversation_short_id)
        {
            return Ok(None);
        }
        self.owner = Some(me);
        if let Err(error) = self.merge_recent(&chat, &mut rows, read_only.then_some(midnight)) {
            if read_only {
                return Ok(None);
            }
            return Err(error);
        }
        let handle = self
            .handles
            .get(&peer)
            .cloned()
            .unwrap_or_else(|| name.into());
        Ok(Some((chat, rows, handle, complete)))
    }
}
