// Adapted from etrnkz/tiktok-api-rs e76afef (MIT, see LICENSE.tiktok-api-rs).
// Preserve the tested protobuf request format. Validate both the acknowledgement
// and the persisted outgoing message before reporting success.
#[path = "direct.rs"]
mod direct;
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
#[cfg(not(test))]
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

#[cfg(test)]
type MockReplies = std::collections::VecDeque<(&'static str, Result<Vec<u8>>)>;

pub struct Inbox {
    http: Client,
    cookie: header::HeaderValue,
    chats: Vec<Chat>,
    recent: HashMap<String, Vec<MessageBody>>,
    // Only timestamps of completed restore notices, scoped to this session and chat.
    restored: std::sync::Mutex<HashMap<(String, i64), i64>>,
    handles: HashMap<i64, String>,
    owner: Option<i64>,
    complete: bool,
    resume_cursor: Option<i64>,
    attempted: HashSet<String>,
    stats: Option<crate::activity::Streaks>,
    #[cfg(test)]
    replies: std::sync::Mutex<MockReplies>,
    #[cfg(test)]
    history_anchors: std::sync::Mutex<Vec<i64>>,
}

fn pair(c: &Chat) -> Option<[i64; 2]> {
    if c.conversation_type != 1 {
        return None;
    }
    private_ids(&c.conversation_id)
}

// TikTok can attribute a streak notice to the account that restored it.
// Identify the notification payload, never a word in a person's message.
fn system_notice(row: &MessageBody) -> bool {
    if row.message_type != 1 {
        return false;
    }
    let Ok(serde_json::Value::Object(fields)) = serde_json::from_slice(&row.content) else {
        return false;
    };
    fields.contains_key("template")
        && fields.contains_key("tips")
        && fields.contains_key("fallback_tips")
        && !fields.contains_key("text")
}

// An invitation to restore, a milestone or ordinary message is not a restore.
fn completed_restore(row: &MessageBody) -> bool {
    let Ok(fields) = serde_json::from_slice::<serde_json::Value>(&row.content) else {
        return false;
    };
    ["template", "fallback_tips", "tips"].iter().any(|key| {
        let Some(value) = fields[*key].as_str() else {
            return false;
        };
        let value = value.to_ascii_lowercase();
        if value.contains('?')
            || value.contains("can be restored")
            || value.contains("get your streak restored")
        {
            return false;
        }
        matches!(value.as_str(), "streak_restored" | "streak_restore_success")
            || value.trim_end_matches(['.', '!']) == "streak restored"
            || [
                "streak was restored",
                "streak has been restored",
                "restored your streak",
                "restored the streak",
            ]
            .iter()
            .any(|s| value.contains(s))
    })
}

fn seconds(time: i64) -> i64 {
    if time > 100_000_000_000 {
        time / 1000
    } else {
        time
    }
}

// History can contain older records attributed to neither participant.
// Ignore them only in this exact chat, never as evidence of a
// reply, a day boundary, or permission to send.
fn old_unrelated_row(c: &Chat, ids: [i64; 2], row: &MessageBody, midnight: i64) -> bool {
    let time = seconds(row.create_time);
    time > 0
        && time < midnight
        && !ids.contains(&row.sender)
        && row.conversation_type == 1
        && row.conversation_id == c.conversation_id
        && row.conversation_short_id == c.conversation_short_id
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
            restored: Default::default(),
            handles: HashMap::new(),
            owner: None,
            complete: false,
            resume_cursor: None,
            attempted: HashSet::new(),
            stats: None,
            #[cfg(test)]
            replies: Default::default(),
            #[cfg(test)]
            history_anchors: Default::default(),
        })
    }

    #[cfg(test)]
    async fn post(&self, path: &str, _data: Vec<u8>) -> Result<Vec<u8>> {
        if path == "v1/message/get_by_conversation" {
            let query = Request::decode(_data.as_slice())
                .unwrap()
                .body
                .unwrap()
                .messages_in_conversation_body
                .unwrap();
            self.history_anchors
                .lock()
                .unwrap()
                .push(query.anchor_index);
        }
        let (expected, result) = self
            .replies
            .lock()
            .unwrap()
            .pop_front()
            .expect("unexpected request");
        assert_eq!(expected, path);
        result
    }

    #[cfg(not(test))]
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
        if response.status().as_u16() == 403 {
            return Err("rejected");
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

    // Preserve the original 13 fields unless we have a separate restore timestamp.
    pub(crate) fn append_dm(
        &self,
        output: &mut String,
        chat: &Chat,
        dm: &str,
        rows: &[MessageBody],
        complete: bool,
        midnight: i64,
    ) {
        output.push('|');
        output.push_str(dm);
        output.push('|');
        output.push(if complete { '1' } else { '0' });
        let key = (chat.conversation_id.clone(), chat.conversation_short_id);
        let restore = self.restored.lock().ok().and_then(|events| events.get(&key).copied())
            .filter(|&t| t >= midnight && t <= now() / 1000);
        // Reuse only the verified history already fetched for this chat. The
        // phone applies yesterday's local boundary, including clock changes.
        let earlier = if complete {
            crate::activity::before_today(chat, self.owner, rows, midnight)
        } else { None };
        if restore.is_some() || earlier.is_some() {
            output.push('|');
            if let Some(time) = restore { output.push_str(&time.to_string()); }
        }
        if let Some((oldest, mine, theirs)) = earlier {
            output.push_str(&format!("|{oldest},{mine},{theirs}"));
        }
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
    async fn inbox_page(&self, cursor: i64, page: u64) -> Result<GetMessagesByUserInitBody> {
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
        if r.status_code != 0 {
            return Err("rejected");
        }
        if r.seqid != 203 {
            return Err("incomplete");
        }
        InitPayloadWrapper::decode(&*r.payload)
            .ok()
            .and_then(|w| w.init_body)
            .ok_or("incomplete")
    }

    fn merge_page(&mut self, batch: GetMessagesByUserInitBody, seen: &mut HashSet<String>) {
        for mut msg in batch.messages {
            // Only keep matching evidence for display, never inbox message text.
            if msg.create_time > 0
                && msg.server_message_id > 0
                && msg.status == 0
                && msg.sender > 0
                && (1..1000).contains(&msg.message_type)
                && !system_notice(&msg)
            {
                msg.content = Vec::new();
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
                self.chats.push(c)
            }
        }
    }

    pub async fn load(&mut self) -> Result<()> {
        self.complete = false;
        self.resume_cursor = None;
        self.owner = None;
        self.recent.clear();
        self.chats.clear();
        let pages = self.read_pages(0, false).await;
        if matches!(pages, Err("login" | "rejected")) {
            return pages;
        }
        if self.stats.is_none() {
            self.stats = self.streaks().await;
        }
        self.identify_owner();
        pages
    }

    async fn read_pages(&mut self, mut cursor: i64, recovery: bool) -> Result<()> {
        let mut seen: HashSet<_> = self
            .chats
            .iter()
            .map(|c| c.conversation_id.clone())
            .collect();
        let mut cursors = HashSet::from([0, cursor]);
        // Reserve time for the selected chat's history inside the preparation timeout.
        let seconds = if recovery { 10 } else { 20 };
        let deadline = tokio::time::Instant::now() + Duration::from_secs(seconds);
        let offset = if recovery { 200 } else { 0 };
        for page in 0..100 {
            let mut result = Err("network");
            for attempt in 0..=1 {
                if attempt == 1 {
                    tokio::time::sleep(Duration::from_millis(350)).await;
                }
                result = tokio::time::timeout_at(
                    deadline,
                    self.inbox_page(cursor, offset + page * 2 + attempt),
                )
                .await
                .unwrap_or(Err("network"));
                let stalled = result
                    .as_ref()
                    .is_ok_and(|b| b.has_more && cursors.contains(&b.next_cursor));
                if !stalled && !matches!(result, Err("network" | "incomplete")) {
                    break;
                }
                if stalled && attempt == 0 {
                    // Keep useful rows even if the next cursor is stale.
                    if let Ok(batch) = result {
                        self.merge_page(batch, &mut seen);
                    }
                    result = Err("incomplete");
                }
                if tokio::time::Instant::now() >= deadline {
                    break;
                }
            }
            let batch = match result {
                Ok(batch) => batch,
                Err("network" | "incomplete")
                    if page > 0 || !self.chats.is_empty() || !self.recent.is_empty() =>
                {
                    break
                }
                Err(e) => return Err(e),
            };
            let done = !batch.has_more;
            cursor = batch.next_cursor;
            self.merge_page(batch, &mut seen);
            if done {
                self.complete = true;
                break;
            }
            if !cursors.insert(cursor) {
                // This cursor loops. A new first page can provide a different chain.
                cursor = 0;
                break;
            }
            if tokio::time::Instant::now() >= deadline {
                break;
            }
        }
        // Consume at most one recovery pass per inbox, shared across all recipients.
        if !self.complete && !recovery {
            self.resume_cursor = Some(cursor);
        }
        Ok(())
    }

    fn identify_owner(&mut self) {
        let chats = &self.chats;
        self.owner = owner(chats).or_else(|| {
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
    }

    pub async fn resolve(
        &mut self,
        name: &str,
        pin: &str,
        is_group: bool,
    ) -> Result<(Chat, String, String)> {
        self.resolve_with_names(name, pin, is_group, true).await
    }

    pub(crate) async fn resolve_with_names(
        &mut self,
        name: &str,
        pin: &str,
        is_group: bool,
        refresh_name: bool,
    ) -> Result<(Chat, String, String)> {
        let first = self.resolve_loaded(name, pin, is_group, refresh_name).await;
        let needs_page = matches!(first, Err("inbox"))
            || (is_group && matches!(first, Err("incomplete")))
            || (self.owner.is_none() && matches!(first, Err("account")));
        if !needs_page || self.complete {
            return first;
        }
        let Some(cursor) = self.resume_cursor.take() else {
            return first;
        };
        let previous = self.owner;
        self.read_pages(cursor, true).await?;
        self.identify_owner();
        if previous.is_some() && self.owner != previous {
            self.owner = None;
            return Err("account");
        }
        self.resolve_loaded(name, pin, is_group, refresh_name).await
    }

    async fn resolve_loaded(
        &mut self,
        name: &str,
        pin: &str,
        is_group: bool,
        refresh_name: bool,
    ) -> Result<(Chat, String, String)> {
        if is_group {
            // Without the signed-in user ID we cannot distinguish our own messages.
            self.owner.filter(|id| *id > 0).ok_or("account")?;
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
        if refresh_name && !self.handles.contains_key(&id) {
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
        midnight: i64,
        read_only: bool,
        owner: Option<i64>,
    ) -> Result<(Vec<MessageBody>, bool)> {
        self.history_pages(c, midnight, read_only, owner, None)
            .await
    }

    async fn history_pages(
        &self,
        c: &Chat,
        midnight: i64,
        read_only: bool,
        owner: Option<i64>,
        mut first: Option<MessagesInConversationResponseBody>,
    ) -> Result<(Vec<MessageBody>, bool)> {
        let saved_lookup = !read_only && owner.is_some();
        let owner = owner.or(self.owner);
        // Never infer that the friend is silent from one side of a busy chat.
        // Keep positive evidence even when a subsequent page is unavailable.
        let mut rows = Vec::new();
        let mut anchor = 0;
        let mut seen = HashSet::from([0]);
        let small_first_page = first.is_none();
        // Use the phone's midnight as the history boundary. Bound slow reads
        // inside the 12-second direct lookup so an earlier page is still usable.
        let deadline = tokio::time::Instant::now() + Duration::from_secs(10);
        for index in 0.. {
            if tokio::time::Instant::now() >= deadline {
                break;
            }
            let limit = if index == 0 { 20 } else { 100 };
            let fetch = || async {
                tokio::time::timeout_at(deadline, self.message_page(c, limit, anchor))
                    .await
                    .unwrap_or(Err("network"))
            };
            let mut result = match first.take() {
                Some(page) => Ok(page),
                None => fetch().await,
            };
            if index == 0 && matches!(result, Err("network" | "incomplete"))
                && tokio::time::Instant::now() + Duration::from_millis(350) < deadline
            {
                tokio::time::sleep(Duration::from_millis(350)).await;
                result = fetch().await;
            }
            let mut page = match result {
                Ok(page) => page,
                Err("network" | "incomplete") if !rows.is_empty() => break,
                Err(e) => return Err(e),
            };
            // Check the conversation before filtering any historical rows.
            if c.conversation_type == 1 && !page.messages.is_empty() {
                let me = owner.ok_or("account")?;
                let ids = pair(c).filter(|ids| ids.contains(&me)).ok_or("account")?;
                // TikTok can list the same two participants in either order.
                // The short ID and both participants must still match.
                for row in &mut page.messages {
                    if row.conversation_id != c.conversation_id
                        && same_chat(&row.conversation_id, &c.conversation_id)
                        && row.conversation_short_id == c.conversation_short_id
                    {
                        row.conversation_id.clone_from(&c.conversation_id);
                    }
                }
                page.messages
                    .retain(|row| !old_unrelated_row(c, ids, row, midnight));
                if !page.messages.is_empty() {
                    let short = Self::verified_short(&c.conversation_id, me, &page.messages);
                    if short != Some(c.conversation_short_id) {
                        // Rediscover a stale short ID only when the pair still matches.
                        if saved_lookup && short.is_some() {
                            return Err("stale");
                        }
                        // A conflict must never take the partial-history send path.
                        return Err(if read_only { "incomplete" } else { "account" });
                    }
                }
            }
            // Notices have already been processed. Only timestamps, IDs and
            // status are needed across pages, never the contents of a busy chat.
            for row in &mut page.messages {
                row.content = Vec::new();
            }
            let empty = page.messages.is_empty();
            rows.extend(page.messages);
            if !page.has_more {
                return Ok((rows, !empty));
            }
            if c.conversation_type != 1 && crate::activity::covers_today(c, &rows, owner, midnight)
            {
                return Ok((rows, true));
            }
            if crate::activity::day_known(c, &rows, owner, midnight) {
                return Ok((rows, true));
            }
            // Only an explicit activity check needs a reply. An outgoing message
            // already settles the send decision even when more pages exist.
            if !read_only && crate::activity::covers_today(c, &rows, owner, midnight) {
                return Ok((rows, false));
            }
            if page.next_cursor > 0 && seen.insert(page.next_cursor) {
                anchor = page.next_cursor;
            } else {
                // One side is enough to show a message, but not to decide
                // whether the other person replied. With no cursor, widen
                // the initial 20-message read once, without retrying a send.
                let widen = index == 0
                    && small_first_page
                    && page.next_cursor == 0
                    && ((read_only && c.conversation_type == 1)
                        || !crate::activity::usable_page(c, &rows, owner, midnight, read_only));
                if !widen {
                    break;
                }
            }
        }
        if crate::activity::usable_page(c, &rows, owner, midnight, read_only) {
            Ok((rows, false))
        } else {
            Err("partial")
        }
    }

    async fn read_messages(
        &self,
        c: &Chat,
        limit: i32,
    ) -> Result<MessagesInConversationResponseBody> {
        self.message_page(c, limit, 0).await
    }

    async fn message_page(
        &self,
        c: &Chat,
        limit: i32,
        anchor_index: i64,
    ) -> Result<MessagesInConversationResponseBody> {
        let query = MessagesInConversationRequestBody {
            conversation_id: c.conversation_id.clone(),
            conversation_type: c.conversation_type,
            conversation_short_id: c.conversation_short_id,
            direction: 1,
            anchor_index,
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
        let mut page = response.messages_in_conversation_body.ok_or("incomplete")?;
        let mut restored = 0;
        for row in &page.messages {
            if !system_notice(row) {
                continue;
            }
            if c.conversation_type == 1 {
                if row.conversation_type != 1
                    || row.conversation_short_id != c.conversation_short_id
                    || !same_chat(&row.conversation_id, &c.conversation_id)
                {
                    return Err("account");
                }
                if row.status == 0
                    && row.server_message_id > 0
                    && pair(c).is_some_and(|ids| ids.contains(&row.sender))
                    && completed_restore(row)
                {
                    restored = restored.max(seconds(row.create_time));
                }
            }
        }
        if restored > 0 {
            let key = (c.conversation_id.clone(), c.conversation_short_id);
            self.restored
                .lock()
                .map_err(|_| "incomplete")?
                .entry(key)
                .and_modify(|old| *old = (*old).max(restored))
                .or_insert(restored);
        }
        page.messages.retain(|row| !system_notice(row));
        Ok(page)
    }

    // The authenticated streak must identify a single private pair.
    fn streak_pair(&self, peer: i64) -> Option<(i64, String)> {
        let stats = self.stats.as_ref()?;
        let pairs = stats
            .records
            .iter()
            .filter(|s| s.kind == 1)
            .filter_map(|s| private_ids(&s.chat).map(|ids| (s, ids)));
        let mut shared = pairs.clone().next()?.1.to_vec();
        for (_, ids) in pairs.clone() {
            shared.retain(|id| ids.contains(id));
        }
        let me = match (self.owner, shared.as_slice()) {
            (Some(me), ids) if ids.contains(&me) => me,
            (None, [me]) => *me,
            _ => return None,
        };
        if me == peer
            || self
                .chats
                .iter()
                .filter_map(pair)
                .any(|ids| !ids.contains(&me))
        {
            return None;
        }
        let mut matches = pairs.filter(|(_, ids)| ids.contains(&peer));
        let (record, _) = matches.next()?;
        if matches.next().is_some() || record.days < 3 || record.end_at <= 0 {
            return None;
        }
        Some((me, record.chat.clone()))
    }

    async fn streak_activity(&self, peer: i64, midnight: i64) -> Result<String> {
        let (me, id) = self.streak_pair(peer).ok_or("missing")?;
        let mut previews = self.recent.iter().filter(|(key, _)| same_chat(key, &id));
        let preview = previews.next();
        if previews.next().is_some() {
            return Err("ambiguous");
        }
        let (key, recent) = preview
            .map(|(key, rows)| (key.as_str(), rows.as_slice()))
            .unwrap_or((id.as_str(), &[]));
        let preview = self.verified_activity(key, me, recent, midnight, false);
        let short = Self::verified_short(key, me, recent).unwrap_or(0);
        let chat = Chat {
            conversation_id: if short > 0 {
                key.to_owned()
            } else {
                id.clone()
            },
            conversation_short_id: short,
            conversation_type: 1,
            ..Default::default()
        };
        // A one-sided preview is useful evidence, not a complete activity
        // check. Look up the conversation and follow its history cursor.
        let fallback = || preview.clone().ok_or("incomplete");
        let page = match self.read_messages(&chat, 100).await {
            Ok(page) => page,
            Err("network" | "incomplete") if preview.is_some() => return fallback(),
            Err(error) => return Err(error),
        };
        let Some(returned) = page.messages.first() else {
            return fallback();
        };
        if !same_chat(&id, &returned.conversation_id)
            || returned.conversation_short_id <= 0
            || (short > 0 && short != returned.conversation_short_id)
        {
            return Err("incomplete");
        }
        let actual = Chat {
            conversation_id: returned.conversation_id.clone(),
            conversation_short_id: returned.conversation_short_id,
            ..chat
        };
        let (mut rows, complete) = match self
            .history_pages(&actual, midnight, true, Some(me), Some(page))
            .await
        {
            Ok(history) => history,
            Err("partial" | "network") if preview.is_some() => return fallback(),
            Err(error) => return Err(error),
        };
        if preview.is_some()
            && short == actual.conversation_short_id
            && key == actual.conversation_id
        {
            rows.extend_from_slice(recent);
        }
        let Some(activity) =
            self.verified_activity(&actual.conversation_id, me, &rows, midnight, true)
        else {
            return fallback();
        };
        Ok(format!("{activity}||{}", u8::from(complete)))
    }

    // Only use server messages for the exact conversation and its two participants.
    // An inbox preview can prove a send, but missing messages cannot prove silence.
    pub fn include_recent(
        &self,
        chat: &Chat,
        rows: &mut Vec<MessageBody>,
        midnight: i64,
    ) -> Result<()> {
        let ids = pair(chat).ok_or("account")?;
        let me = self.owner.ok_or("account")?;
        if !ids.contains(&me) || chat.conversation_short_id <= 0 {
            return Err("account");
        }
        rows.retain(|row| !old_unrelated_row(chat, ids, row, midnight));
        let recent = self
            .recent
            .get(&chat.conversation_id)
            .into_iter()
            .flatten()
            .filter(|row| !old_unrelated_row(chat, ids, row, midnight));
        let invalid = |row: &MessageBody| {
            row.conversation_id != chat.conversation_id
                || row.conversation_short_id != chat.conversation_short_id
                || row.conversation_type != 1
                || ((1..1000).contains(&row.message_type) && !ids.contains(&row.sender))
        };
        if rows.iter().any(invalid) || recent.clone().any(invalid) {
            return Err("account");
        }
        for row in recent {
            if !rows
                .iter()
                .any(|m| m.server_message_id == row.server_message_id)
            {
                rows.push(row.clone());
            }
        }
        Ok(())
    }

    // The inbox row is missing. Require the pinned account, an unambiguous
    // streak pair and a real short ID from this session, never a guessed ID.
    pub async fn recover_friend(
        &mut self,
        name: &str,
        pin: &str,
        error: &'static str,
        midnight: i64,
    ) -> Result<(Chat, Vec<MessageBody>)> {
        if !valid_handle(name) || !matches!(error, "inbox" | "unavailable" | "network" | "missing")
        {
            return Err(error);
        }
        let peer = pin.parse::<i64>().map_err(|_| error)?;
        let (me, id) = self.streak_pair(peer).ok_or(error)?;
        let mut chat = Chat {
            conversation_id: id,
            conversation_type: 1,
            ..Default::default()
        };
        let page = match self.read_messages(&chat, 100).await {
            Ok(page) => Some(page),
            Err("network" | "incomplete") => None,
            Err(e) => return Err(e),
        };
        let first = page.as_ref().and_then(|p| p.messages.first())
            .or_else(|| self.recent.get(&chat.conversation_id)?.first())
            .ok_or(error)?;
        if !same_chat(&first.conversation_id, &chat.conversation_id) || first.conversation_short_id <= 0 {
            return Err("account");
        }
        chat.conversation_short_id = first.conversation_short_id;
        self.owner = Some(me);
        // Inbox discovery may miss this chat. Use the same checked cursor walk as
        // a normal send instead of treating the first page as the entire day.
        let mut rows = match page {
            Some(page) if !page.messages.is_empty() => {
                let first_rows = page.messages.clone();
                match self.history_pages(&chat, midnight, false, Some(me), Some(page)).await {
                    Ok((rows, _)) => rows,
                    Err("partial" | "network") => first_rows,
                    Err("stale") => return Err("account"),
                    Err(e) => return Err(e),
                }
            }
            _ => Vec::new(),
        };
        self.include_recent(&chat, &mut rows, midnight)?;
        if !rows.iter().any(|r| {
            r.status == 0
                && r.server_message_id > 0
                && r.create_time > 0
                && (1..1000).contains(&r.message_type)
        }) {
            return Err(error);
        }
        Ok((chat, rows))
    }

    fn verified_short(id: &str, me: i64, rows: &[MessageBody]) -> Option<i64> {
        let ids = private_ids(id)?;
        let short = rows.first()?.conversation_short_id;
        if short <= 0
            || !ids.contains(&me)
            || rows.iter().any(|r| {
                r.conversation_id != id
                    || r.conversation_type != 1
                    || r.conversation_short_id != short
                    || ((1..1000).contains(&r.message_type) && !ids.contains(&r.sender))
            })
        {
            return None;
        }
        Some(short)
    }

    fn verified_activity(
        &self,
        id: &str,
        me: i64,
        rows: &[MessageBody],
        midnight: i64,
        direct_page: bool,
    ) -> Option<String> {
        let short = Self::verified_short(id, me, rows)?;
        let chat = Chat {
            conversation_id: id.into(),
            conversation_short_id: short,
            conversation_type: 1,
            ..Default::default()
        };
        // A direct history page can reach yesterday without containing any
        // activity today. Sparse inbox previews cannot prove that.
        let reaches_yesterday = direct_page
            && rows.iter().any(|r| {
                let t = if r.create_time > 100_000_000_000 {
                    r.create_time / 1000
                } else {
                    r.create_time
                };
                t > 0
                    && t < midnight
                    && r.status == 0
                    && r.server_message_id > 0
                    && (1..1000).contains(&r.message_type)
            });
        (reaches_yesterday || crate::activity::observed_today(&chat, rows, Some(me), midnight))
            .then(|| crate::activity::summary(&chat, Some(me), rows, self.stats.as_ref()))
    }

    pub async fn recover_activity(
        &self,
        name: &str,
        pin: &str,
        midnight: i64,
        error: &'static str,
    ) -> Result<String> {
        if !valid_handle(name) || !matches!(error, "missing" | "inbox" | "unavailable" | "network")
        {
            return Err(error);
        }
        let peer = pin.parse::<i64>().map_err(|_| error)?;
        match self.streak_activity(peer, midnight).await {
            Ok(activity) => Ok(format!("ok|{peer}|{name}|{activity}")),
            Err("missing") => Err(error),
            Err(reason) => Err(reason),
        }
    }

    #[cfg(any(target_os = "android", test))]
    pub async fn web_target(&mut self, c: &Chat) -> Result<String> {
        let me = self.owner.filter(|id| *id > 0).ok_or("account")?;
        let target = if c.conversation_type == 2 {
            let name = c.conversation_core_info.as_ref().ok_or("missing")?.name.trim();
            if group(&self.chats, name, self.complete)?.conversation_id != c.conversation_id {
                return Err("account");
            }
            name.to_string()
        } else {
            // A saved handle may have been reassigned. Resolve the pinned ID
            // again because the web header identifies a chat by username.
            let ids = pair(c).filter(|ids| ids.contains(&me)).ok_or("account")?;
            let peer = ids.into_iter().find(|id| *id != me).ok_or("account")?;
            handle(self.http.clone(), peer).await.ok_or("username")?
        };
        if !self.attempted.insert(c.conversation_id.clone()) {
            return Err("duplicate");
        }
        Ok(target)
    }

    #[cfg(any(target_os = "android", test))]
    pub async fn confirm_web(&self, c: &Chat, before: &[MessageBody], text: &str, started: i64) -> Result<()> {
        let me = self.owner.filter(|id| *id > 0).ok_or(UNCERTAIN)?;
        if !self.attempted.contains(&c.conversation_id) || started <= 0 || text.trim().is_empty() {
            return Err(UNCERTAIN);
        }
        for delay in [500, 1200, 2400] {
            tokio::time::sleep(Duration::from_millis(delay)).await;
            if let Ok(page) = self.read_messages(c, 30).await {
                if page.messages.iter().any(|m| {
                    let time = if m.create_time > 100_000_000_000 { m.create_time / 1000 } else { m.create_time };
                    time >= started && time <= now() / 1000 + 1
                        && m.server_message_id > 0
                        && !before.iter().any(|old| old.server_message_id == m.server_message_id)
                        && confirmed(c, m, Some(me), m.server_message_id, text)
                }) {
                    return Ok(());
                }
            }
        }
        Err(UNCERTAIN)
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
            if let Ok(page) = self.read_messages(&c, 20).await {
                if page
                    .messages
                    .iter()
                    .any(|m| confirmed(&c, m, self.owner, id, text))
                {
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
        && serde_json::from_slice::<serde_json::Value>(&m.content)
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
    const INIT: &str = "v2/message/get_by_user_init";
    const HISTORY: &str = "v1/message/get_by_conversation";
    #[test]
    fn web_readback_needs_new_outgoing_text_and_never_submits() {
        let mut api = sample_inbox();
        let c = direct("0:1:11:22");
        api.owner = Some(11);
        let fresh = MessageBody {
            conversation_short_id: c.conversation_short_id,
            sender: 11,
            content: br#"{"text":"test"}"#.to_vec(),
            create_time: 120,
            ..reply()
        };
        assert_eq!(run(api.confirm_web(&c, &[], "test", 120)), Err(UNCERTAIN));
        api.attempted.insert(c.conversation_id.clone());
        let mut old = fresh.clone();
        old.server_message_id = 28;
        api.replies.get_mut().unwrap().extend([
            (HISTORY, Ok(history_batch(vec![
                old.clone(),
                MessageBody { create_time: 119, ..fresh.clone() },
                MessageBody { sender: 22, ..fresh.clone() },
                MessageBody { conversation_short_id: 3, ..fresh.clone() },
                MessageBody { content: vec![], ..fresh.clone() },
            ], 0, false))),
            (HISTORY, Ok(history_batch(vec![fresh], 0, false))),
        ]);
        assert_eq!(run(api.confirm_web(&c, &[old], "test", 120)), Ok(()));
        assert!(api.replies.lock().unwrap().is_empty());
    }
    fn sample_inbox() -> Inbox {
        let mut api = Inbox::new("sessionid=fixture").unwrap();
        api.stats = Some(crate::activity::Streaks {
            records: ["0:1:11:22", "0:1:33:11"]
                .into_iter()
                .map(|chat| crate::activity::Streak {
                    chat: chat.into(),
                    kind: 1,
                    days: 14,
                    end_at: 300,
                    active_before: 250,
                    ..Default::default()
                })
                .collect(),
        });
        api
    }
    fn reply() -> MessageBody {
        MessageBody {
            conversation_id: "0:1:11:22".into(),
            conversation_type: 1,
            conversation_short_id: 77,
            message_type: 7,
            create_time: 120,
            sender: 22,
            server_message_id: 42,
            content: vec![0xff],
            ..Default::default()
        }
    }
    fn batch(cursor: i64, conversations: Vec<Chat>, messages: Vec<MessageBody>) -> Vec<u8> {
        let body = GetMessagesByUserInitBody {
            next_cursor: cursor,
            has_more: cursor != 0,
            conversations,
            messages,
        };
        DmRestResponse {
            seqid: 203,
            payload: InitPayloadWrapper {
                init_body: Some(body),
            }
            .encode_to_vec(),
            ..Default::default()
        }
        .encode_to_vec()
    }
    fn run<F: std::future::Future>(task: F) -> F::Output {
        tokio::runtime::Builder::new_current_thread()
            .enable_all()
            .build()
            .unwrap()
            .block_on(task)
    }

    fn dm_session() -> crate::Session {
        let mut api = sample_inbox();
        api.handles.insert(22, "friend".into());
        crate::Session {
            rt: tokio::runtime::Builder::new_current_thread()
                .enable_all()
                .build()
                .unwrap(),
            api,
            ready: false,
            prepared: None,
            output: Default::default(),
        }
    }
    fn target_dm() -> Chat {
        Chat {
            is_participant: true,
            conversation_short_id: 77,
            ..direct("0:1:11:22")
        }
    }
    fn dm_page(rows: Vec<MessageBody>) -> Vec<u8> {
        history_batch(rows, 0, false)
    }
    fn history_batch(rows: Vec<MessageBody>, next_cursor: i64, has_more: bool) -> Vec<u8> {
        Response {
            cmd: 301,
            body: Some(ResponseBody {
                messages_in_conversation_body: Some(MessagesInConversationResponseBody {
                    messages: rows,
                    next_cursor,
                    has_more,
                }),
                ..Default::default()
            }),
            ..Default::default()
        }
        .encode_to_vec()
    }
    fn prepare_dm(session: &mut crate::Session, mode: i32, saved: &str) -> String {
        let saved = std::ffi::CString::new(saved).unwrap();
        unsafe {
            let output = crate::streak_prepare(
                session,
                c"friend".as_ptr(),
                c"22".as_ptr(),
                0,
                100,
                mode,
                saved.as_ptr(),
            );
            assert!(!output.is_null());
            std::ffi::CStr::from_ptr(output)
                .to_str()
                .unwrap()
                .to_owned()
        }
    }
    fn learn_dm() -> String {
        let mut first = dm_session();
        first.api.replies.get_mut().unwrap().extend([
            (INIT, Ok(batch(0, vec![target_dm()], vec![]))),
            (HISTORY, Ok(dm_page(vec![reply()]))),
        ]);
        let result = prepare_dm(&mut first, 1, "");
        assert!(result.starts_with("ok|22|friend|0|120|"));
        assert!(first.prepared.is_none());
        result.split('|').nth(11).unwrap().to_owned()
    }

    #[test]
    fn linked_dm_checks_history_without_requesting_any_inbox_page() {
        let saved = learn_dm();
        assert!(!saved.contains("fixture"));
        for mode in [1, 2] {
            let mut next = dm_session();
            let mine = MessageBody {
                sender: 11,
                ..reply()
            };
            next.api
                .replies
                .get_mut()
                .unwrap()
                .push_back((HISTORY, Ok(dm_page(vec![mine]))));
            let result = prepare_dm(&mut next, mode, &saved);
            // Both clients use this timestamp to skip an existing outgoing DM.
            assert!(result.starts_with("ok|22|friend|120|0|120|"));
            assert_eq!(result.split('|').nth(11), Some(saved.as_str()));
            assert!(!next.ready && next.api.chats.is_empty());
            assert_eq!(next.prepared.is_some(), mode == 2);
            assert!(next.api.attempted.is_empty());
            assert!(next.api.replies.get_mut().unwrap().is_empty());
        }
    }

    #[test]
    fn first_saved_chat_uses_its_verified_owner_for_a_partial_page() {
        let mut s = dm_session();
        let mine = MessageBody {
            sender: 11,
            ..reply()
        };
        s.api.replies.get_mut().unwrap().extend([
            (HISTORY, Ok(history_batch(vec![mine], 0, true))),
            (HISTORY, Err("network")),
        ]);
        let result = prepare_dm(&mut s, 1, &learn_dm());
        assert!(result.starts_with("ok|22|friend|120|0|120|"));
        assert!(result.ends_with("|0"));
        assert!(!s.ready && s.prepared.is_none());
    }

    #[test]
    fn old_non_member_rows_cannot_hide_todays_send_or_reply() {
        for (kind, count, answered) in [(1, 2, false), (7, 3, false), (7, 2, true)] {
            let mut s = dm_session();
            let mine = MessageBody {
                sender: 11,
                server_message_id: 43,
                ..reply()
            };
            let old = MessageBody {
                create_time: 90,
                server_message_id: 41,
                ..reply()
            };
            let mut page = vec![mine, old];
            if answered {
                page.push(reply());
            }
            for index in 0..count {
                page.push(MessageBody {
                    sender: 55,
                    message_type: kind,
                    create_time: 80 - index,
                    server_message_id: 40 - index,
                    ..reply()
                });
            }
            s.api.replies.get_mut().unwrap().extend([
                (INIT, Ok(batch(0, vec![target_dm()], page.clone()))),
                (HISTORY, Ok(history_batch(page, 45, true))),
            ]);
            let result = prepare_dm(&mut s, 1, "");
            assert!(result.split('|').nth(12) == Some("1"), "history must cover local midnight");
            let fields: Vec<_> = result.split('|').collect();
            assert_eq!(fields[3], "120");
            assert_eq!(fields[4], if answered { "120" } else { "90" });
            assert!(fields[11].starts_with("dm1,"));
            assert!(s.prepared.is_none() && s.api.attempted.is_empty());
        }
    }

    #[test]
    fn historical_outsider_is_never_proof_of_a_complete_day() {
        let mut api = sample_inbox();
        let chat = target_dm();
        let old = MessageBody {
            sender: 55,
            create_time: 90,
            ..reply()
        };
        for row in [
            MessageBody {
                create_time: 100,
                ..old.clone()
            },
            MessageBody {
                create_time: 0,
                ..old.clone()
            },
            MessageBody {
                conversation_short_id: 88,
                ..old.clone()
            },
            MessageBody {
                conversation_id: "0:1:11:55".into(),
                ..old.clone()
            },
        ] {
            api.replies
                .get_mut()
                .unwrap()
                .push_back((HISTORY, Ok(dm_page(vec![reply(), row]))));
            assert_eq!(
                run(api.history(&chat, 100, true, Some(11))),
                Err("incomplete")
            );
        }
        api.replies.get_mut().unwrap().extend([
            (
                HISTORY,
                Ok(history_batch(vec![reply(), old.clone()], 23, true)),
            ),
            (HISTORY, Err("network")),
            (HISTORY, Ok(dm_page(vec![old]))),
        ]);
        let (rows, complete) = run(api.history(&chat, 100, true, Some(11))).unwrap();
        assert!(!complete && rows.len() == 1);
        let (rows, complete) = run(api.history(&chat, 100, true, Some(11))).unwrap();
        assert!(rows.is_empty() && !complete);
    }

    #[test]
    fn one_sided_page_without_a_cursor_widens_before_reporting_incomplete() {
        for first_sender in [11, 22] {
            let mut s = dm_session();
            let first = MessageBody {
                sender: first_sender,
                ..reply()
            };
            let other = MessageBody {
                sender: 33 - first_sender,
                server_message_id: 41,
                create_time: 111,
                ..reply()
            };
            s.api.replies.get_mut().unwrap().extend([
                (HISTORY, Ok(history_batch(vec![first.clone()], 0, true))),
                (HISTORY, Ok(history_batch(vec![first, other], 0, true))),
            ]);
            let result = prepare_dm(&mut s, 1, &learn_dm());
            assert!(result.split('|').nth(12) == Some("1"));
            assert_eq!(s.api.history_anchors.get_mut().unwrap().as_slice(), &[0, 0]);
            assert!(s.prepared.is_none() && s.api.attempted.is_empty());
        }
    }

    #[test]
    fn older_history_finds_an_external_send_below_a_page_of_replies() {
        let mut s = dm_session();
        let mine = MessageBody {
            sender: 11,
            server_message_id: 41,
            create_time: 105,
            ..reply()
        };
        s.api.replies.get_mut().unwrap().extend([
            (HISTORY, Ok(history_batch(vec![reply()], 1_i64 << 40, true))),
            (HISTORY, Ok(history_batch(vec![mine], 1_i64 << 39, true))),
        ]);
        let result = prepare_dm(&mut s, 1, &learn_dm());
        assert!(result.starts_with("ok|22|friend|105|120|120|"));
        assert!(result.split('|').nth(12) == Some("1"));
        assert_eq!(
            s.api.history_anchors.get_mut().unwrap().as_slice(),
            &[0, 1_i64 << 40]
        );
        assert!(!s.ready && s.prepared.is_none());
        assert!(s.api.replies.get_mut().unwrap().is_empty());
    }

    #[test]
    fn interrupted_history_does_not_turn_a_send_into_an_assumed_wait() {
        let repeated = MessageBody {
            sender: 11,
            ..reply()
        };
        for last in [Err("network"), Ok(history_batch(vec![repeated], 45, true))] {
            let mut s = dm_session();
            let mine = MessageBody {
                sender: 11,
                ..reply()
            };
            s.api.replies.get_mut().unwrap().extend([
                (HISTORY, Ok(history_batch(vec![mine], 45, true))),
                (HISTORY, last),
            ]);
            let result = prepare_dm(&mut s, 1, &learn_dm());
            assert!(result.starts_with("ok|22|friend|120|0|"));
            assert!(result.ends_with("|0"));
            assert!(s.api.replies.get_mut().unwrap().is_empty() && s.prepared.is_none());
        }
    }

    #[test]
    fn cached_dm_cannot_cross_logins_peers_or_membership_checks() {
        let saved = learn_dm();
        let mut api = sample_inbox();
        api.owner = Some(11);
        for (pin, hint) in [("33", saved.clone()), ("22", saved.replace(",77,", ",88,"))] {
            assert!(run(api.direct_dm("friend", pin, &hint, 100, false))
                .unwrap()
                .is_none());
        }
        assert!(api.saved_dm(&direct("0:1:11:22"), "22").is_none());
        api.cookie = header::HeaderValue::from_static("sessionid=other-fixture");
        assert!(run(api.direct_dm("friend", "22", &saved, 100, false))
            .unwrap()
            .is_none());
        for mode in [0, 2] {
            let mut s = dm_session();
            s.api
                .replies
                .get_mut()
                .unwrap()
                .push_back((INIT, Ok(batch(0, vec![direct("0:1:11:22")], vec![]))));
            if mode == 2 {
                s.rt.block_on(s.api.load()).unwrap();
                s.ready = true;
            }
            assert_eq!(prepare_dm(&mut s, mode, &saved), "membership");
            assert!(s.prepared.is_none());
        }
    }

    #[test]
    fn expired_streak_rechecks_membership_before_auto_restore() {
        let mut s = dm_session();
        let streak = &mut s.api.stats.as_mut().unwrap().records[0];
        streak.restore_until = now() / 1000 + 600;
        streak.remaining = Some(1);
        s.api.replies.get_mut().unwrap().extend([
            (INIT, Ok(batch(0, vec![target_dm()], vec![]))),
            (HISTORY, Ok(dm_page(vec![reply()]))),
        ]);
        assert!(prepare_dm(&mut s, 2, &learn_dm()).starts_with("ok|"));
        assert!(s.ready && s.prepared.unwrap().0.is_participant);
    }

    #[test]
    fn stale_dm_identifiers_are_replaced_only_after_rediscovery() {
        let saved = learn_dm();
        for rows in [
            vec![],
            vec![MessageBody {
                conversation_short_id: 88,
                ..reply()
            }],
        ] {
            let mut s = dm_session();
            let refreshed = Chat {
                conversation_short_id: 88,
                ..target_dm()
            };
            s.api.replies.get_mut().unwrap().extend([
                (HISTORY, Ok(dm_page(rows))),
                (INIT, Ok(batch(0, vec![refreshed], vec![]))),
                (
                    HISTORY,
                    Ok(dm_page(vec![MessageBody {
                        conversation_short_id: 88,
                        ..reply()
                    }])),
                ),
            ]);
            let result = prepare_dm(&mut s, 2, &saved);
            assert!(result.starts_with("ok|22|friend|0|120|"));
            assert_ne!(result.split('|').nth(11).unwrap(), saved);
            assert_eq!(s.prepared.unwrap().0.conversation_short_id, 88);
            assert!(s.api.attempted.is_empty());
        }
    }

    #[test]
    fn reversed_pair_on_a_verified_history_page_does_not_lose_the_reply() {
        let mut s = dm_session();
        let reversed = MessageBody {
            conversation_id: "0:1:22:11".into(),
            ..reply()
        };
        s.api
            .replies
            .get_mut()
            .unwrap()
            .push_back((HISTORY, Ok(dm_page(vec![reversed]))));
        let result = prepare_dm(&mut s, 1, &learn_dm());
        assert!(result.starts_with("ok|22|friend|0|120|") && result.split('|').nth(12) == Some("1"));
        assert!(!s.ready && s.prepared.is_none());
    }

    #[test]
    fn cached_read_discards_conflicting_history_and_rechecks_pinned_chat() {
        for second_sender in [22, 33] {
            let mut s = dm_session();
            s.api.replies.get_mut().unwrap().extend([
                (
                    HISTORY,
                    Ok(dm_page(vec![MessageBody {
                        sender: 33,
                        ..reply()
                    }])),
                ),
                (INIT, Ok(batch(0, vec![target_dm()], vec![]))),
                (
                    HISTORY,
                    Ok(dm_page(vec![MessageBody {
                        sender: second_sender,
                        ..reply()
                    }])),
                ),
            ]);
            let result = prepare_dm(&mut s, 1, &learn_dm());
            if second_sender == 22 {
                assert!(result.starts_with("ok|22|friend|0|120|") && result.split('|').nth(12) == Some("1"));
            } else {
                assert_eq!(result, "incomplete");
            }
            assert!(s.prepared.is_none() && s.api.attempted.is_empty());
            assert!(s.api.replies.lock().unwrap().is_empty());
        }
    }

    #[test]
    fn restore_notices_are_not_outgoing_messages_in_history_or_previews() {
        let mut s = dm_session();
        let notice = MessageBody {
            message_type: 1,
            sender: 11,
            server_message_id: 41,
            content: br#"{"template":"streak","tips":"restored","fallback_tips":"restored"}"#
                .to_vec(),
            ..reply()
        };
        let mut text = notice.clone();
        text.content = br#"{"text":"streak restored"}"#.to_vec();
        assert!(!system_notice(&text));
        assert!(system_notice(&notice));
        s.api.replies.get_mut().unwrap().extend([
            (INIT, Ok(batch(0, vec![target_dm()], vec![notice.clone()]))),
            (HISTORY, Ok(dm_page(vec![notice, reply()]))),
        ]);
        let result = prepare_dm(&mut s, 2, "");
        assert!(result.starts_with("ok|22|friend|0|120|120|"), "{result}");
        assert_eq!(s.prepared.unwrap().1.len(), 1);
        assert!(s.api.attempted.is_empty());
    }

    #[test]
    fn restore_is_separate_from_a_send_and_never_inferred_from_an_offer() {
        let saved = learn_dm();
        for (template, confirmed) in [
            ("streak_restored", true),
            ("restore_available", false),
            ("Get your streak restored", false),
        ] {
            let mut s = dm_session();
            let event = MessageBody {
                message_type: 1,
                sender: 11,
                server_message_id: 41,
                content: serde_json::to_vec(&serde_json::json!({
                    "template":template, "tips":"", "fallback_tips":""
                }))
                .unwrap(),
                ..reply()
            };
            s.api
                .replies
                .get_mut()
                .unwrap()
                .push_back((HISTORY, Ok(dm_page(vec![event, reply()]))));
            let result = prepare_dm(&mut s, 1, &saved);
            assert!(result.starts_with("ok|22|friend|0|120|120|"), "{result}");
            assert_eq!(result.split('|').nth(13), confirmed.then_some("120"));
            assert!(s.prepared.is_none());
        }
    }

    #[test]
    fn send_checks_ignore_old_outsiders_only_inside_the_verified_chat() {
        let saved = learn_dm();
        for direct in [true, false] {
            let mut s = dm_session();
            let old = MessageBody {
                sender: 55,
                create_time: 90,
                server_message_id: 40,
                ..reply()
            };
            let mine = MessageBody {
                sender: 11,
                server_message_id: 43,
                ..reply()
            };
            if !direct {
                s.api
                    .replies
                    .get_mut()
                    .unwrap()
                    .push_back((INIT, Ok(batch(0, vec![target_dm()], vec![old.clone()]))));
            }
            s.api
                .replies
                .get_mut()
                .unwrap()
                .push_back((HISTORY, Ok(dm_page(vec![mine, old]))));
            let result = prepare_dm(&mut s, 2, if direct { &saved } else { "" });
            assert!(result.starts_with("ok|22|friend|120|0|120|"), "{result}");
            assert_eq!(s.prepared.unwrap().1.len(), 1);
            assert!(s.api.attempted.is_empty());
        }
    }

    #[test]
    fn direct_history_rejection_or_foreign_sender_never_prepares_a_send() {
        let saved = learn_dm();
        for (response, reason) in [
            (Err("rejected"), "rejected"),
            (Err("login"), "login"),
            (
                Ok(dm_page(vec![MessageBody {
                    sender: 33,
                    ..reply()
                }])),
                "account",
            ),
            (
                Ok(dm_page(vec![MessageBody {
                    conversation_id: "0:1:11:33".into(),
                    ..reply()
                }])),
                "account",
            ),
        ] {
            let mut s = dm_session();
            s.api
                .replies
                .get_mut()
                .unwrap()
                .push_back((HISTORY, response));
            assert_eq!(prepare_dm(&mut s, 2, &saved), reason);
            assert!(s.prepared.is_none() && s.api.attempted.is_empty());
        }
    }

    #[test]
    fn later_failure_keeps_earlier_rows_and_message_evidence() {
        let mut api = sample_inbox();
        api.replies.get_mut().unwrap().extend([
            (INIT, Ok(batch(9, vec![direct("0:1:33:11")], vec![reply()]))),
            (INIT, Err("network")),
            (INIT, Err("incomplete")),
        ]);
        run(api.load()).unwrap();
        assert!(!api.complete);
        assert_eq!(api.chats.len(), 1);
        assert_eq!(api.owner, Some(11));
        assert!(api.recent["0:1:11:22"][0].content.is_empty());
        api.replies
            .get_mut()
            .unwrap()
            .push_back((HISTORY, Err("network")));
        let snapshot = run(api.recover_activity("friend", "22", 100, "inbox")).unwrap();
        assert!(snapshot.starts_with("ok|22|friend|0|120|120|14|"));
        assert!(api.replies.lock().unwrap().is_empty());
    }
    #[test]
    fn repeated_cursor_can_recover_and_deduplicates() {
        let mut api = sample_inbox();
        let first = batch(42, vec![direct("0:1:11:22")], vec![]);
        api.replies.get_mut().unwrap().extend([
            (INIT, Ok(first.clone())),
            (INIT, Ok(first)),
            (INIT, Ok(batch(0, vec![direct("0:1:33:11")], vec![]))),
        ]);
        run(api.load()).unwrap();
        assert!(api.complete);
        assert_eq!(api.chats.len(), 2);
        assert_eq!(api.owner, Some(11));
    }
    #[test]
    fn missing_recipient_resumes_pagination_before_preparing_a_send() {
        let mut api = sample_inbox();
        api.handles.insert(22, "friend".into());
        let target = Chat {
            is_participant: true,
            conversation_short_id: 77,
            ..direct("0:1:11:22")
        };
        let history = Response {
            cmd: 301,
            body: Some(ResponseBody {
                messages_in_conversation_body: Some(MessagesInConversationResponseBody {
                    messages: vec![MessageBody {
                        sender: 11,
                        ..reply()
                    }],
                    next_cursor: 0,
                    has_more: true,
                }),
                ..Default::default()
            }),
            ..Default::default()
        };
        api.replies.get_mut().unwrap().extend([
            (INIT, Ok(batch(42, vec![direct("0:1:33:11")], vec![]))),
            (INIT, Err("network")),
            (INIT, Err("network")),
            (INIT, Ok(batch(0, vec![target], vec![]))),
            (HISTORY, Ok(history.encode_to_vec())),
        ]);
        run(api.load()).unwrap();
        assert_eq!(api.resume_cursor, Some(42));
        let mut session = crate::Session {
            rt: tokio::runtime::Builder::new_current_thread()
                .enable_all()
                .build()
                .unwrap(),
            api,
            ready: true,
            prepared: None,
            output: Default::default(),
        };
        let result = unsafe {
            let ptr = crate::streak_prepare(
                &mut session,
                c"friend".as_ptr(),
                c"22".as_ptr(),
                0,
                100,
                0,
                c"".as_ptr(),
            );
            std::ffi::CStr::from_ptr(ptr).to_str().unwrap()
        };
        // The recovered page shows today's earlier outgoing message. Both apps skip it.
        assert!(result.starts_with("ok|22|friend|120|0|120|"));
        assert_eq!(session.api.chats.len(), 2);
        assert!(session.api.complete && session.api.resume_cursor.is_none());
        assert!(session.api.attempted.is_empty());
        assert!(session.api.replies.lock().unwrap().is_empty());
    }

    #[test]
    fn looping_page_restarts_once_and_never_overrides_membership() {
        let mut api = sample_inbox();
        api.replies.get_mut().unwrap().extend([
            (INIT, Ok(batch(42, vec![direct("0:1:33:11")], vec![]))),
            (INIT, Ok(batch(42, vec![], vec![]))),
            (INIT, Ok(batch(42, vec![], vec![]))),
            (INIT, Ok(batch(7, vec![direct("0:1:11:22")], vec![]))),
            (INIT, Err("network")),
            (INIT, Err("network")),
        ]);
        run(api.load()).unwrap();
        assert_eq!(api.resume_cursor, Some(0));
        assert_eq!(run(api.resolve("friend", "22", false)), Err("membership"));
        assert_eq!(api.chats.len(), 2);
        assert!(api.resume_cursor.is_none() && !api.complete);
        assert_eq!(run(api.resolve("other", "44", false)), Err("inbox"));
        assert!(api.replies.lock().unwrap().is_empty());
    }

    #[test]
    fn quiet_streak_requires_verified_history_not_a_preview() {
        let api = sample_inbox();
        let old = MessageBody {
            create_time: 90,
            ..reply()
        };
        let check = |rows: &[MessageBody], direct| {
            api.verified_activity("0:1:11:22", 11, rows, 100, direct)
        };
        assert!(check(std::slice::from_ref(&old), false).is_none());
        assert!(check(std::slice::from_ref(&old), true)
            .unwrap()
            .starts_with("0|90|90|"));
        assert!(check(&[], true).is_none());
        assert!(check(
            &[MessageBody {
                sender: 99,
                ..old.clone()
            }],
            true
        )
        .is_none());
        assert!(check(
            &[MessageBody {
                server_message_id: 0,
                ..old
            }],
            true
        )
        .is_none());
    }

    #[test]
    fn a_verified_preview_can_use_either_private_id_order_but_cannot_prove_silence() {
        let mut api = sample_inbox();
        api.stats.as_mut().unwrap().records[0].chat = "0:1:22:11".into();
        api.recent.insert("0:1:11:22".into(), vec![reply()]);
        api.replies
            .get_mut()
            .unwrap()
            .push_back((HISTORY, Err("network")));
        let result = run(api.recover_activity("friend", "22", 100, "inbox")).unwrap();
        assert!(result.starts_with("ok|22|friend|0|120|"));
        assert_eq!(result.split('|').count(), 11);
        api.recent.clear();
        api.replies
            .get_mut()
            .unwrap()
            .push_back((HISTORY, Err("rejected")));
        assert_eq!(
            run(api.recover_activity("friend", "22", 100, "inbox")),
            Err("rejected")
        );
    }

    #[test]
    fn group_checks_follow_other_members_until_my_message_or_midnight() {
        let midnight = 1_800_000_000;
        let chat = Chat {
            conversation_id: "90".into(), conversation_short_id: 90,
            conversation_type: 2, is_participant: true, ..Default::default()
        };
        let incoming = MessageBody {
            conversation_type: 2, conversation_id: chat.conversation_id.clone(),
            conversation_short_id: 90, sender: 22, create_time: (midnight + 60) * 1000,
            message_type: 7, server_message_id: 100, ..Default::default()
        };
        for offset in [0, -1] {
            let mut api = sample_inbox();
            api.owner = Some(11);
            let mine = MessageBody {
                sender: 11, create_time: (midnight + offset) * 1000,
                server_message_id: 99, ..incoming.clone()
            };
            for (row, cursor) in [(incoming.clone(), 5), (mine, 6)] {
                api.replies.get_mut().unwrap().push_back((
                    HISTORY, Ok(history_batch(vec![row], cursor, true))
                ));
            }
            let (rows, _) = run(api.history(&chat, midnight, false, None)).unwrap();
            assert_eq!(api.history_anchors.get_mut().unwrap().as_slice(), &[0, 5]);
            assert!(crate::activity::can_check_group(&chat, &rows));
            assert_eq!(api.activity(&chat, &rows).split('|').next().unwrap().parse::<i64>().unwrap(), midnight + offset);
        }
    }

    #[test]
    fn busy_day_finds_my_midnight_dm_beyond_five_pages_and_stops_at_yesterday() {
        let midnight = 1_800_000_000;
        for offset in [0, -1] {
            let mut api = sample_inbox();
            api.owner = Some(11);
            for page in 0..6 {
                let incoming = (0..100).map(|n| MessageBody {
                    server_message_id: 3000 - page * 100 - n,
                    create_time: (midnight + 800 - page * 100 - n) * 1000,
                    ..reply()
                }).collect();
                api.replies.get_mut().unwrap().push_back((
                    HISTORY, Ok(history_batch(incoming, page + 1, true))
                ));
            }
            let mine = MessageBody {
                sender: 11,
                server_message_id: 40,
                create_time: (midnight + offset) * 1000,
                ..reply()
            };
            api.replies.get_mut().unwrap().push_back((
                HISTORY, Ok(history_batch(vec![mine], 7, true))
            ));
            let chat = target_dm();
            let (rows, _) = run(api.history(&chat, midnight, false, None)).unwrap();
            assert_eq!(api.history_anchors.get_mut().unwrap().as_slice(), &[0, 1, 2, 3, 4, 5, 6]);
            let latest = api.activity(&chat, &rows);
            assert_eq!(latest.split('|').next().unwrap().parse::<i64>().unwrap(), midnight + offset);
            assert!(api.attempted.is_empty());
        }
    }

    #[test]
    fn recovered_send_checks_the_next_page_for_my_existing_dm() {
        let mut api = sample_inbox();
        let mine = MessageBody {
            sender: 11,
            server_message_id: 41,
            create_time: 105,
            ..reply()
        };
        api.replies.get_mut().unwrap().extend([
            (HISTORY, Ok(history_batch(vec![reply()], 47, true))),
            (HISTORY, Ok(dm_page(vec![mine]))),
        ]);
        let (_, rows) = run(api.recover_friend("friend", "22", "inbox", 100)).unwrap();
        assert!(rows.iter().any(|row| row.sender == 11 && row.create_time == 105));
        assert_eq!(api.history_anchors.get_mut().unwrap().as_slice(), &[0, 47]);
        assert!(api.attempted.is_empty());
    }

    #[test]
    fn send_stops_on_my_first_confirmed_message_without_reading_for_a_reply() {
        let mut api = sample_inbox();
        api.owner = Some(11);
        let mine = MessageBody { sender: 11, ..reply() };
        api.replies.get_mut().unwrap().extend([
            (HISTORY, Ok(history_batch(vec![mine], 47, true))),
            (HISTORY, Err("network")),
        ]);
        let (rows, _) = run(api.history(&target_dm(), 100, false, None)).unwrap();
        assert_eq!(rows.len(), 1);
        assert_eq!(api.history_anchors.get_mut().unwrap().as_slice(), &[0]);
        assert!(api.attempted.is_empty());
    }

    #[test]
    fn one_sided_preview_follows_history_and_finds_outgoing_dm_on_next_page() {
        let mut api = sample_inbox();
        api.recent.insert("0:1:11:22".into(), vec![reply()]);
        let mine = MessageBody {
            sender: 11,
            server_message_id: 41,
            create_time: 105,
            ..reply()
        };
        api.replies.get_mut().unwrap().extend([
            (HISTORY, Ok(history_batch(vec![reply()], 47, true))),
            (HISTORY, Ok(dm_page(vec![mine]))),
        ]);
        let result = run(api.recover_activity("friend", "22", 100, "inbox")).unwrap();
        assert!(result.starts_with("ok|22|friend|105|120|120|") && result.ends_with("||1"));
        assert_eq!(api.history_anchors.get_mut().unwrap().as_slice(), &[0, 47]);
        assert!(api.attempted.is_empty());
    }

    #[test]
    fn pinned_streak_can_read_by_id_without_an_inbox_row() {
        let mut api = sample_inbox();
        let body = ResponseBody {
            messages_in_conversation_body: Some(MessagesInConversationResponseBody {
                messages: vec![reply()],
                next_cursor: 0,
                has_more: true,
            }),
            ..Default::default()
        };
        let response = Response {
            cmd: 301,
            body: Some(body),
            ..Default::default()
        };
        api.replies
            .get_mut()
            .unwrap()
            .push_back((HISTORY, Ok(response.encode_to_vec())));
        let snapshot = run(api.recover_activity("friend", "22", 100, "missing")).unwrap();
        assert!(snapshot.starts_with("ok|22|friend|0|120|120|14|"));
        assert!(api.chats.is_empty());
        for error in ["membership", "login", "rejected", "ambiguous", "account"] {
            assert_eq!(
                run(api.recover_activity("friend", "22", 100, error)),
                Err(error)
            );
        }
        assert_eq!(api.streak_pair(11), None);
        assert_eq!(api.streak_pair(99), None);
        let rows = &mut api.stats.as_mut().unwrap().records;
        rows.push(rows[0].clone());
        assert_eq!(api.streak_pair(22), None);
    }
    #[test]
    fn only_explicit_partial_send_mode_can_prepare_a_verified_streak_from_a_preview() {
        let mut api = sample_inbox();
        api.owner = Some(11);
        api.merge_page(
            GetMessagesByUserInitBody {
                messages: vec![reply()],
                ..Default::default()
            },
            &mut HashSet::new(),
        );
        let mut session = crate::Session {
            rt: tokio::runtime::Builder::new_current_thread()
                .enable_all()
                .build()
                .unwrap(),
            api,
            ready: true,
            prepared: None,
            output: Default::default(),
        };
        for read in [1, 0, 2] {
            if read != 0 {
                session
                    .api
                    .replies
                    .get_mut()
                    .unwrap()
                    .push_back((HISTORY, Err("network")));
            }
            let output = unsafe {
                let ptr = crate::streak_prepare(
                    &mut session,
                    c"friend".as_ptr(),
                    c"22".as_ptr(),
                    0,
                    100,
                    read,
                    c"".as_ptr(),
                );
                assert!(!ptr.is_null());
                std::ffi::CStr::from_ptr(ptr).to_str().unwrap()
            };
            if read != 0 {
                assert!(output.starts_with("ok|22|friend|0|120|"));
            } else {
                assert_eq!(output, "inbox");
            }
            assert_eq!(session.prepared.is_some(), read == 2);
        }
        let (chat, _, _) = session.prepared.unwrap();
        assert_eq!(chat.conversation_short_id, 77);
        assert!(!chat.is_participant); // A recovery cannot authorize spending a restore.
        assert!(session.api.attempted.is_empty());
    }

    #[test]
    fn unverified_recipients_and_conflicting_evidence_never_prepare_a_send() {
        let mut api = sample_inbox();
        api.owner = Some(11);
        for error in ["login", "membership", "ambiguous", "account", "rejected"] {
            assert_eq!(
                run(api.recover_friend("friend", "22", error, 100)),
                Err(error)
            );
        }
        for pin in ["", "11", "99"] {
            assert_eq!(
                run(api.recover_friend("friend", pin, "inbox", 100)),
                Err("inbox")
            );
        }
        api.replies.get_mut().unwrap().extend([
            (HISTORY, Err("network")),
            (HISTORY, Err("network")),
            (HISTORY, Err("rejected")),
        ]);
        assert_eq!(
            run(api.recover_friend("friend", "22", "inbox", 100)),
            Err("inbox")
        );
        api.recent.insert(
            "0:1:11:22".into(),
            vec![MessageBody {
                sender: 33,
                ..reply()
            }],
        );
        assert_eq!(
            run(api.recover_friend("friend", "22", "inbox", 100)),
            Err("account")
        );
        api.recent.insert("0:1:11:22".into(), vec![reply()]);
        assert_eq!(
            run(api.recover_friend("friend", "22", "inbox", 100)),
            Err("rejected")
        );
        assert!(api.replies.lock().unwrap().is_empty());
    }

    fn mock_delivery(api: &mut Inbox) {
        let ack = Response {
            cmd: 100,
            body: Some(ResponseBody {
                send_message_body: Some(SendMessageResponseBody {
                    server_message_id: 43,
                    ..Default::default()
                }),
                ..Default::default()
            }),
            ..Default::default()
        };
        let sent = MessageBody {
            sender: 11,
            server_message_id: 43,
            content: br#"{"text":"test"}"#.to_vec(),
            ..reply()
        };
        api.replies.get_mut().unwrap().extend([
            ("v1/message/send", Ok(ack.encode_to_vec())),
            (HISTORY, Ok(dm_page(vec![sent]))),
        ]);
    }

    #[test]
    fn restore_checks_membership_without_history_and_cannot_send() {
        let mut s = dm_session();
        s.api
            .replies
            .get_mut()
            .unwrap()
            .push_back((INIT, Ok(batch(0, vec![target_dm()], vec![]))));
        let prepared = prepare_dm(&mut s, 3, &learn_dm());
        assert!(prepared.starts_with("ok|22|friend|0|0|0|"), "{prepared}");
        let out = unsafe { crate::streak_send(&mut s, c"test".as_ptr()) };
        assert!(!out.is_null());
        assert_eq!(
            unsafe { std::ffi::CStr::from_ptr(out) }.to_str().unwrap(),
            "invalid"
        );
        assert!(s.prepared.is_none() && s.api.attempted.is_empty());
        assert!(s.api.replies.get_mut().unwrap().is_empty());
        let mut denied = dm_session();
        let mut other = target_dm();
        other.is_participant = false;
        denied
            .api
            .replies
            .get_mut()
            .unwrap()
            .push_back((INIT, Ok(batch(0, vec![other], vec![]))));
        assert_eq!(prepare_dm(&mut denied, 3, &learn_dm()), "membership");
        assert!(denied.prepared.is_none());
    }

    #[test]
    fn checked_send_never_retries_a_lost_receipt() {
        let mut s = dm_session();
        s.api.handles.clear();
        s.api.replies.get_mut().unwrap().extend([
            (INIT, Ok(batch(0, vec![target_dm()], vec![]))),
            (HISTORY, Ok(dm_page(vec![reply()]))),
            ("v1/message/send", Err("network")),
        ]);
        assert!(prepare_dm(&mut s, 2, "").starts_with("ok|22|friend|"));
        for expected in ["unconfirmed", "missing"] {
            let result = unsafe { crate::streak_send(&mut s, c"test".as_ptr()) };
            assert!(!result.is_null());
            assert_eq!(
                unsafe { std::ffi::CStr::from_ptr(result) }
                    .to_str()
                    .unwrap(),
                expected
            );
        }
        assert!(s.api.replies.get_mut().unwrap().is_empty());
    }

    #[test]
    fn direct_dm_uses_the_verified_chat_once_and_checks_the_receipt_without_inbox() {
        let mut s = dm_session();
        s.api
            .replies
            .get_mut()
            .unwrap()
            .push_back((HISTORY, Ok(dm_page(vec![reply()]))));
        mock_delivery(&mut s.api);
        assert!(prepare_dm(&mut s, 2, &learn_dm()).starts_with("ok|22|friend|0|120|"));
        for expected in ["ok", "missing"] {
            let output = unsafe { crate::streak_send(&mut s, c"test".as_ptr()) };
            assert!(!output.is_null());
            let result = unsafe { std::ffi::CStr::from_ptr(output) };
            assert_eq!(result.to_str().unwrap(), expected);
        }
        assert!(s.api.replies.get_mut().unwrap().is_empty());
        assert!(!s.ready && s.prepared.is_none());
    }

    #[test]
    fn recovered_private_send_needs_a_receipt_and_readback_and_cannot_repeat() {
        let mut api = sample_inbox();
        api.recent.insert("0:1:11:22".into(), vec![reply()]);
        api.replies
            .get_mut()
            .unwrap()
            .push_back((HISTORY, Err("network")));
        mock_delivery(&mut api);
        let (chat, before) = run(api.recover_friend("friend", "22", "inbox", 100)).unwrap();
        assert_eq!(
            run(api.send(chat.clone(), before.clone(), "test")),
            Ok(())
        );
        assert_eq!(run(api.send(chat, before, "test")), Err("duplicate"));
        assert!(api.replies.lock().unwrap().is_empty());
    }

    #[test]
    fn partial_history_keeps_known_outgoing_message_and_rejects_foreign_chat() {
        let mut api = sample_inbox();
        api.owner = Some(11);
        let chat = Chat {
            conversation_short_id: 77,
            ..direct("0:1:11:22")
        };
        api.recent.insert(
            chat.conversation_id.clone(),
            vec![MessageBody {
                sender: 11,
                ..reply()
            }],
        );
        let mut rows = vec![];
        api.include_recent(&chat, &mut rows, 100).unwrap();
        api.include_recent(&chat, &mut rows, 100).unwrap();
        assert_eq!(rows.len(), 1);
        assert!(api.activity(&chat, &rows).starts_with("120|0|120|"));
        assert_eq!(
            api.include_recent(&direct("0:1:11:22"), &mut rows, 100),
            Err("account")
        );
    }

    #[test]
    fn fallback_never_infers_silence_or_accepts_unrelated_messages() {
        let api = sample_inbox();
        let check = |rows: &[MessageBody]| api.verified_activity("0:1:11:22", 11, rows, 100, false);
        assert!(check(&[reply()]).is_some());
        assert!(check(&[]).is_none());
        for invalid in [
            MessageBody {
                create_time: 99,
                ..reply()
            },
            MessageBody {
                sender: 33,
                ..reply()
            },
            MessageBody {
                conversation_type: 2,
                ..reply()
            },
            MessageBody {
                conversation_id: "0:1:11:33".into(),
                ..reply()
            },
            MessageBody {
                conversation_short_id: 0,
                ..reply()
            },
        ] {
            assert!(check(&[invalid]).is_none());
        }
        assert!(check(&[
            reply(),
            MessageBody {
                conversation_short_id: 88,
                ..reply()
            }
        ])
        .is_none());
    }

    // Independent IM init-v2 wire fixtures. Encoding the first page with our
    // own protobuf type would silently reproduce a wrong field mapping.
    #[test]
    fn resume_uses_the_64_bit_next_cursor_not_the_user_sync_cursor() {
        let mut api = sample_inbox();
        // Field 3 = 7, field 4 = 2^32 + 42, field 5 = true.
        let page = vec![
            0x08, 0xcb, 0x01, 0x32, 0x0d, 0xda, 0x0c, 0x0a, 0x18, 0x07, 0x20, 0xaa, 0x80, 0x80,
            0x80, 0x10, 0x28, 0x01,
        ];
        api.replies.get_mut().unwrap().extend([
            (INIT, Ok(page)),
            (INIT, Err("network")),
            (INIT, Err("network")),
        ]);
        run(api.load()).unwrap();
        assert!(!api.complete);
        assert_eq!(api.resume_cursor, Some((1_i64 << 32) + 42));
    }

    #[test]
    fn final_page_can_still_contain_a_nonzero_cursor() {
        let mut api = sample_inbox();
        // Field 3 = 7, field 4 = 42, field 5 = false.
        let page = vec![
            0x08, 0xcb, 0x01, 0x32, 0x09, 0xda, 0x0c, 0x06, 0x18, 0x07, 0x20, 0x2a, 0x28, 0x00,
        ];
        api.replies.get_mut().unwrap().extend([
            (INIT, Ok(page)),
            (INIT, Err("network")),
            (INIT, Err("network")),
        ]);
        run(api.load()).unwrap();
        assert!(api.complete);
        assert_eq!(api.replies.lock().unwrap().len(), 2);
    }

    #[test]
    fn a_large_cursor_with_zero_low_bits_still_reaches_the_selected_friend() {
        let mut api = sample_inbox();
        api.handles.insert(22, "friend".into());
        // The next cursor is 2^32, so its low 32 bits cannot serve as has_more.
        let page = vec![
            0x08, 0xcb, 0x01, 0x32, 0x0d, 0xda, 0x0c, 0x0a, 0x18, 0x07, 0x20, 0x80, 0x80, 0x80,
            0x80, 0x10, 0x28, 0x01,
        ];
        let target = Chat {
            is_participant: true,
            ..direct("0:1:11:22")
        };
        api.replies.get_mut().unwrap().extend([
            (INIT, Ok(page)),
            (INIT, Ok(batch(0, vec![target.clone()], vec![]))),
        ]);
        run(api.load()).unwrap();
        assert_eq!(run(api.resolve("friend", "22", false)).unwrap().0, target);
        assert!(api.complete);
        assert!(api.attempted.is_empty());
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
