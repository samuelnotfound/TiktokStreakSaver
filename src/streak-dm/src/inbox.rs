// Adapted from etrnkz/tiktok-api-rs e76afef (MIT, see LICENSE.tiktok-api-rs).
// Preserve the tested protobuf request format. Validate both the acknowledgement
// and the persisted outgoing message before reporting success.
#[path = "directory.rs"]
mod directory;
#[path = "restore.rs"]
mod restore;
use crate::proto::*;
use prost::Message;
use reqwest::{header, Client};
use std::{
    collections::{HashMap, HashSet},
    time::{Duration, SystemTime, UNIX_EPOCH},
};
use uuid::Uuid;

pub type Result<T> = std::result::Result<T, &'static str>;
pub type Chat = ConversationInfoV2;
const HOST: &str = "https://im-api-sg.tiktok.com";
// Compatibility defaults from TikTokConfig::default and DmRestClient::build_headers.
const CLIENT_ID: &str = "7647502364471903776";
const UA:&str="Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/148.0.0.0 Safari/537.36";
const UNCERTAIN: &str = "unconfirmed";
fn now() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or_default()
        .as_millis() as i64
}
fn kv(k: &str, v: &str) -> DmKeyValue {
    DmKeyValue {
        key: k.into(),
        value: v.into(),
    }
}

#[derive(Clone, PartialEq, Message)]
struct Page {
    #[prost(int64, required, tag = "1")]
    cursor: i64,
}
#[derive(Clone, PartialEq, Message)]
struct PageRequest {
    #[prost(message, required, tag = "203")]
    page: Page,
}

pub struct Inbox {
    http: Client,
    cookie: header::HeaderValue,
    chats: Vec<Chat>,
    recent: HashMap<String, Vec<MessageBody>>,
    handles: HashMap<i64, String>,
    owner: Option<i64>,
    complete: bool,
    attempted: HashSet<String>,
    stats: Option<crate::activity::Streaks>,
}

fn pair(c: &Chat) -> Option<[i64; 2]> {
    if c.conversation_type != 1 {
        return None;
    }
    private_ids(&c.conversation_id)
}
pub(crate) fn private_ids(chat: &str) -> Option<[i64; 2]> {
    let (a, b) = chat.strip_prefix("0:1:")?.split_once(':')?;
    if [a, b]
        .iter()
        .any(|v| v.starts_with('0') || !v.bytes().all(|b| b.is_ascii_digit()))
    {
        return None;
    }
    let (a, b) = (a.parse().ok()?, b.parse().ok()?);
    (a > 0 && b > 0 && a != b).then_some([a, b])
}
pub(crate) fn same_chat(a: &str, b: &str) -> bool {
    match (private_ids(a), private_ids(b)) {
        (Some(x), Some(y)) => x == y || x == [y[1], y[0]],
        _ => false,
    }
}
fn owner(chats: &[Chat]) -> Option<i64> {
    let mut ids = chats.iter().filter_map(pair);
    let mut shared = ids.next()?.to_vec();
    for p in ids {
        shared.retain(|id| p.contains(id));
    }
    if shared.len() == 1 {
        Some(shared[0])
    } else {
        None
    }
}
fn valid_handle(name: &str) -> bool {
    !name.is_empty()
        && name.len() <= 64
        && name
            .bytes()
            .all(|c| c.is_ascii_alphanumeric() || c == b'.' || c == b'_')
}
async fn handle(http: Client, id: i64) -> Option<String> {
    // Public username redirect only. The client never follows the link or attaches session cookies.
    let r = http
        .get(format!("https://www.tiktok.com/share/user/{id}"))
        .send()
        .await
        .ok()?;
    if !r.status().is_redirection() {
        return None;
    }
    let url = r
        .url()
        .join(r.headers().get(header::LOCATION)?.to_str().ok()?)
        .ok()?;
    if url.origin().ascii_serialization() != "https://www.tiktok.com" {
        return None;
    }
    let h = url.path().trim_end_matches('/').strip_prefix("/@")?;
    valid_handle(h).then(|| h.to_owned())
}
fn group<'a>(chats: &'a [Chat], name: &str, complete: bool) -> Result<&'a Chat> {
    if !complete || name.trim().is_empty() {
        return Err("incomplete");
    }
    let mut found = chats.iter().filter(|c| {
        c.conversation_type == 2
            && c.is_participant
            && c.conversation_core_info
                .as_ref()
                .is_some_and(|core| core.name.trim() == name.trim())
    });
    let only = found.next().ok_or("missing")?;
    if found.next().is_some() {
        return Err("ambiguous");
    }
    Ok(only)
}

impl Inbox {
    pub fn new(value: &str) -> Result<Self> {
        let mut cookie = header::HeaderValue::from_str(value).map_err(|_| "login")?;
        cookie.set_sensitive(true);
        if !value.split(';').any(|item| {
            item.trim()
                .strip_prefix("sessionid=")
                .is_some_and(|v| !v.is_empty())
        }) {
            return Err("login");
        }
        let http = Client::builder()
            .redirect(reqwest::redirect::Policy::none())
            .timeout(Duration::from_secs(15))
            .user_agent(UA)
            .build()
            .map_err(|_| "network")?;
        Ok(Self {
            http,
            cookie,
            chats: vec![],
            recent: HashMap::new(),
            handles: HashMap::new(),
            owner: None,
            complete: false,
            attempted: HashSet::new(),
            stats: None,
        })
    }

    async fn post(&self, path: &str, data: Vec<u8>) -> Result<Vec<u8>> {
        let mut response = self
            .http
            .post(format!("{HOST}/{path}"))
            .header(header::CONTENT_TYPE, "application/x-protobuf")
            .header(header::ACCEPT, "application/x-protobuf")
            .header(header::COOKIE, self.cookie.clone())
            .header(header::ORIGIN, "https://www.tiktok.com")
            .header(header::REFERER, "https://www.tiktok.com/messages")
            .body(data)
            .send()
            .await
            .map_err(|_| "network")?;
        if response.status().as_u16() == 401 {
            return Err("login");
        }
        if !response.status().is_success() {
            return Err("network");
        }
        let mut bytes = Vec::new();
        while let Some(chunk) = response.chunk().await.map_err(|_| "network")? {
            if bytes.len() + chunk.len() > 8 * 1024 * 1024 {
                return Err("incomplete");
            }
            bytes.extend_from_slice(&chunk)
        }
        Ok(bytes)
    }

    pub fn activity(&self, c: &Chat, rows: &[MessageBody]) -> String {
        crate::activity::summary(c, self.owner, rows, self.stats.as_ref())
    }

    // The mobile streak endpoint accepts the session cookie only. Never forward
    // the inbox cookie collection or follow redirects to other hosts.
    fn mobile_cookie(&self) -> Option<header::HeaderValue> {
        let cookie = self
            .cookie
            .to_str()
            .ok()?
            .split(';')
            .map(str::trim)
            .find(|v| v.starts_with("sessionid="))?;
        let mut header = header::HeaderValue::from_str(cookie).ok()?;
        header.set_sensitive(true);
        Some(header)
    }
    pub(super) fn display_fallback(&self, chat: &Chat, midnight: i64) -> Option<String> {
        let rows = self.recent.get(&chat.conversation_id)?;
        // No inference of silence from a partial page. Require a real, same-day
        // message in this exact chat before showing anything from the inbox.
        crate::activity::observed_today(chat, rows, self.owner, midnight)
            .then(|| self.activity(chat, rows))
    }

    async fn streaks(&self) -> Option<crate::activity::Streaks> {
        let header = self.mobile_cookie()?;
        let mut response = self
            .http
            .get("https://api-va.tiktokv.com/tiktok/v1/im/streaks/get")
            .header(header::COOKIE, header)
            .timeout(Duration::from_secs(7))
            .send()
            .await
            .ok()?;
        if !response.status().is_success()
            || !response
                .headers()
                .get(header::CONTENT_TYPE)?
                .to_str()
                .ok()?
                .contains("protobuf")
        {
            return None;
        }
        let mut bytes = Vec::new();
        while let Some(chunk) = response.chunk().await.ok()? {
            if bytes.len() + chunk.len() > 4 * 1024 * 1024 {
                return None;
            }
            bytes.extend_from_slice(&chunk);
        }
        if bytes.is_empty() {
            return None;
        }
        crate::activity::Streaks::decode(bytes.as_slice()).ok()
    }
    pub async fn load(&mut self) -> Result<()> {
        self.complete = false;
        self.recent.clear();
        let mut cursor = 0;
        let mut seen = HashSet::new();
        let mut chats = vec![];
        let mut cursors = HashSet::new();
        for page in 0..25 {
            let msg = DmRestRequest {
                seqid: 203,
                logid: 10001 + page,
                version: "1.7.0".into(),
                req_type: 3,
                call_trace: "3035f17:feat/call-trace-plugin".into(),
                metadata: PageRequest {
                    page: Page { cursor },
                }
                .encode_to_vec(),
                device_id: CLIENT_ID.into(),
                device_platform: "web".into(),
                params: vec![
                    kv("aid", "1988"),
                    kv("app_name", "tiktok_web"),
                    kv("channel", "web"),
                    kv("device_platform", "web_pc"),
                    kv("device_id", CLIENT_ID),
                    kv("user_is_login", "true"),
                ],
                field18: 1,
            };
            let data = self
                .post("v2/message/get_by_user_init", msg.encode_to_vec())
                .await?;
            let r = DmRestResponse::decode(&*data).map_err(|_| "incomplete")?;
            if r.status_code == 200005 {
                return Err("login");
            }
            if r.status_code != 0 || r.seqid != 203 {
                return Err("incomplete");
            }
            let batch = InitPayloadWrapper::decode(&*r.payload)
                .ok()
                .and_then(|w| w.init_body)
                .ok_or("incomplete")?;

            for mut msg in batch.messages {
                // Only keep matching evidence for display, never inbox message text.
                if msg.create_time > 0
                    && msg.server_message_id > 0
                    && msg.status == 0
                    && msg.sender > 0
                    && (1..1000).contains(&msg.message_type)
                {
                    msg.content = String::new();
                    self.recent
                        .entry(msg.conversation_id.clone())
                        .or_default()
                        .push(msg);
                }
            }
            for c in batch.conversations {
                if c.conversation_short_id > 0
                    && !c.conversation_id.is_empty()
                    && seen.insert(c.conversation_id.clone())
                {
                    chats.push(c)
                }
            }
            if batch.has_more == 0 {
                self.complete = true;
                break;
            }
            if batch.cursor <= 0 || !cursors.insert(batch.cursor) {
                break;
            }
            cursor = batch.cursor;
        }
        if self.stats.is_none() {
            self.stats = self.streaks().await;
        }
        self.owner = owner(&chats).or_else(|| {
            let extra: Vec<_> = self
                .stats
                .as_ref()?
                .records
                .iter()
                .filter(|r| r.kind == 1)
                .map(|r| Chat {
                    conversation_id: r.chat.clone(),
                    conversation_type: 1,
                    ..Default::default()
                })
                .collect();
            let me = owner(&extra)?;
            chats
                .iter()
                .filter_map(pair)
                .all(|p| p.contains(&me))
                .then_some(me)
        });
        self.chats = chats;
        Ok(())
    }

    pub async fn resolve(
        &mut self,
        name: &str,
        pin: &str,
        is_group: bool,
    ) -> Result<(Chat, String, String)> {
        if is_group {
            let c = group(&self.chats, name, self.complete)?;
            return Ok((c.clone(), String::new(), String::new()));
        }
        let me = self.owner.ok_or("account")?;
        let peer = |c: &Chat| {
            pair(c)
                .filter(|p| p.contains(&me))
                .and_then(|p| p.into_iter().find(|id| *id != me))
        };
        let id = if !pin.is_empty() {
            let id = pin.parse::<i64>().map_err(|_| "account")?;
            if id <= 0 || id == me {
                return Err("account");
            }
            id
        } else {
            if !valid_handle(name) {
                return Err("missing");
            }
            let ids: Vec<_> = self.chats.iter().filter_map(peer).collect();
            let find = |h: &HashMap<i64, String>| {
                ids.iter()
                    .copied()
                    .find(|i| h.get(i).is_some_and(|v| v.eq_ignore_ascii_case(name)))
            };
            for chunk in ids.chunks(4) {
                if find(&self.handles).is_some() {
                    break;
                }
                let mut lookups = tokio::task::JoinSet::new();
                for &id in chunk {
                    if self.handles.contains_key(&id) {
                        continue;
                    }
                    let client = self.http.clone();
                    lookups.spawn(async move { (id, handle(client, id).await) });
                }
                while let Some(outcome) = lookups.join_next().await {
                    if let Ok((id, Some(h))) = outcome {
                        self.handles.insert(id, h);
                    }
                }
            }
            find(&self.handles).ok_or_else(|| {
                if !self.complete {
                    "inbox"
                } else if ids.iter().any(|id| !self.handles.contains_key(id)) {
                    "username"
                } else {
                    "missing"
                }
            })?
        };
        let mut rows = self.chats.iter().filter(|c| peer(c) == Some(id));
        let c = rows
            .next()
            .ok_or(if self.complete { "missing" } else { "inbox" })?;
        if rows.next().is_some() {
            return Err("ambiguous");
        }
        if !c.is_participant {
            return Err("membership");
        }
        if !self.handles.contains_key(&id) {
            if let Some(h) = handle(self.http.clone(), id).await {
                self.handles.insert(id, h);
            }
        }
        let h = self
            .handles
            .get(&id)
            .cloned()
            .unwrap_or_else(|| name.to_owned());
        if !valid_handle(&h) {
            return Err("account");
        }
        Ok((c.clone(), id.to_string(), h))
    }

    async fn request(
        &self,
        path: &str,
        cmd: i32,
        body: RequestBody,
        inbox_type: i32,
    ) -> Result<ResponseBody> {
        let req = Request {
            cmd,
            sequence_id: now(),
            sdk_version: "1.7.0".into(),
            refer: 3,
            inbox_type,
            body: Some(body),
            device_id: CLIENT_ID.into(),
            device_platform: "web_pc".into(),
        };
        let data = self.post(path, req.encode_to_vec()).await?;
        let response = Response::decode(&*data).map_err(|_| "incomplete")?;
        if response.cmd != cmd {
            return Err("incomplete");
        }
        if response.status_code != 0 {
            return Err("rejected");
        }
        response.body.ok_or("incomplete")
    }

    pub async fn history(
        &self,
        c: &Chat,
        midnight: Option<i64>,
        read_only: bool,
    ) -> Result<Vec<MessageBody>> {
        let first = self.history_page(c, midnight, 20, false).await;
        if midnight.is_none() || !matches!(first, Err("network" | "incomplete" | "partial")) {
            return first;
        }
        // A busy chat can fill a 20-message page before the first send today.
        // Retry reads only. Never resubmit a message because a read failed.
        let limit = if matches!(first, Err("partial")) {
            100
        } else {
            20
        };
        tokio::time::sleep(Duration::from_millis(350)).await;
        self.history_page(c, midnight, limit, read_only).await
    }

    async fn history_page(
        &self,
        c: &Chat,
        midnight: Option<i64>,
        limit: i32,
        read_only: bool,
    ) -> Result<Vec<MessageBody>> {
        let query = MessagesInConversationRequestBody {
            conversation_id: c.conversation_id.clone(),
            conversation_type: c.conversation_type,
            conversation_short_id: c.conversation_short_id,
            direction: 1,
            limit,
        };
        let response = self
            .request(
                "v1/message/get_by_conversation",
                301,
                RequestBody {
                    messages_in_conversation_body: Some(query),
                    ..Default::default()
                },
                c.inbox_type,
            )
            .await?;
        let page = response.messages_in_conversation_body.ok_or("incomplete")?;
        if let Some(start) = midnight {
            if page.has_more
                && !crate::activity::usable_page(c, &page.messages, self.owner, start, read_only)
            {
                return Err("partial");
            }
        }
        Ok(page.messages)
    }

    pub async fn send(&mut self, c: Chat, before: Vec<MessageBody>, text: &str) -> Result<()> {
        if text.trim().is_empty() {
            return Err("empty");
        }
        if !self.attempted.insert(c.conversation_id.clone()) {
            return Err("duplicate");
        }
        let uuid = Uuid::new_v4().to_string();
        let msg = SendMessageRequestBody {
            conversation_id: c.conversation_id.clone(),
            conversation_type: c.conversation_type,
            conversation_short_id: c.conversation_short_id,
            content: serde_json::json!({"aweType":700,"text":text}).to_string(),
            ext: vec![
                kv("s:client_message_id", &uuid),
                kv("a:entrance_type", "1"),
                kv("s:mode", "0"),
            ],
            message_type: 7,
            ticket: if c.conversation_type == 2 {
                c.ticket.clone()
            } else {
                String::new()
            },
            client_message_id: uuid.clone(),
        };
        let result = self
            .request(
                "v1/message/send",
                100,
                RequestBody {
                    send_message_body: Some(msg),
                    ..Default::default()
                },
                c.inbox_type,
            )
            .await;
        let ack = result
            .map_err(|e| if e == "rejected" { e } else { UNCERTAIN })?
            .send_message_body
            .ok_or(UNCERTAIN)?;
        let id = receipt(&ack, &uuid, &before)?;
        for delay in [500, 1200, 2400] {
            tokio::time::sleep(Duration::from_millis(delay)).await;
            if let Ok(rows) = self.history(&c, None, false).await {
                if rows.iter().any(|m| confirmed(&c, m, self.owner, id, text)) {
                    return Ok(());
                }
            }
        }
        Err(UNCERTAIN)
    }
}
fn receipt(a: &SendMessageResponseBody, uuid: &str, before: &[MessageBody]) -> Result<i64> {
    if a.server_message_id <= 0
        || a.status != 0
        || a.check_code != 0
        || (!a.client_message_id.is_empty() && a.client_message_id != uuid)
        || before
            .iter()
            .any(|m| m.server_message_id == a.server_message_id)
    {
        return Err(UNCERTAIN);
    }
    Ok(a.server_message_id)
}
fn confirmed(c: &Chat, m: &MessageBody, me: Option<i64>, id: i64, text: &str) -> bool {
    m.server_message_id == id
        && m.conversation_id == c.conversation_id
        && m.conversation_type == c.conversation_type
        && m.conversation_short_id == c.conversation_short_id
        && m.status == 0
        && m.message_type == 7
        && me.is_none_or(|sender| sender == m.sender)
        && serde_json::from_str::<serde_json::Value>(&m.content)
            .ok()
            .and_then(|v| v["text"].as_str().map(|s| s == text))
            == Some(true)
}
#[cfg(test)]
mod tests {
    use super::*;
    fn direct(id: &str) -> Chat {
        Chat {
            conversation_id: id.to_string(),
            conversation_type: 1,
            conversation_short_id: 99,
            ..Default::default()
        }
    }
    #[test]
    fn unique_account() {
        let a = direct("0:1:321:222");
        let b = direct("0:1:222:12345");
        assert_eq!(owner(&[a.clone(), b.clone()]), Some(222));
        assert_eq!(owner(&[a]), None);
        assert_eq!(owner(&[b, direct("0:1:123:456")]), None);
        assert_eq!(pair(&direct("0:1:1:1")), None);
        assert_eq!(pair(&direct("0:1:1:10:20")), None);
    }
    #[test]
    fn groups_require_one_exact_match() {
        let g = Chat {
            conversation_type: 2,
            is_participant: true,
            conversation_core_info: Some(ConversationCoreInfo {
                name: "Friends".into(),
                ..Default::default()
            }),
            ..Default::default()
        };
        let list = [g.clone(), g];
        assert!(group(&list[..1], "Friends", true).is_ok());
        assert!(group(&list, "Friends", true).is_err());
        assert!(group(&list[..1], "Friend", true).is_err());
        assert!(group(&list[..1], "Friends", false).is_err());
    }
    #[test]
    fn receipt_must_be_new_and_clean() {
        let mut a = SendMessageResponseBody::default();
        assert!(receipt(&a, "uuid", &[]).is_err());
        a.server_message_id = 4;
        assert_eq!(receipt(&a, "uuid", &[]), Ok(4));
        assert!(receipt(
            &a,
            "uuid",
            &[MessageBody {
                server_message_id: 4,
                ..Default::default()
            }]
        )
        .is_err());
        a.client_message_id = "wrong".into();
        assert!(receipt(&a, "uuid", &[]).is_err());
        a.client_message_id = "uuid".into();
        a.check_code = 1;
        assert!(receipt(&a, "uuid", &[]).is_err());
    }
    #[test]
    fn verify_message_owner_text_and_chat() {
        let c = direct("0:1:11:22");
        let m = MessageBody {
            conversation_id: c.conversation_id.clone(),
            conversation_type: 1,
            conversation_short_id: 99,
            server_message_id: 99,
            message_type: 7,
            sender: 11,
            content: r#"{"text":"🔥"}"#.into(),
            ..Default::default()
        };
        assert!(confirmed(&c, &m, Some(11), 99, "🔥"));
        assert!(!confirmed(&c, &m, Some(22), 99, "🔥"));
        assert!(!confirmed(&c, &m, Some(11), 99, "Hey"));
        assert!(!confirmed(&c, &m, Some(11), 98, "🔥"));
        assert!(!confirmed(&direct("0:1:11:33"), &m, Some(11), 99, "🔥"));
    }
    #[test]
    fn first_page_keeps_zero_cursor() {
        assert_eq!(
            PageRequest {
                page: Page { cursor: 0 }
            }
            .encode_to_vec(),
            [0xda, 0x0c, 2, 8, 0]
        );
    }
}
