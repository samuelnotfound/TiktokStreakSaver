//! Private streaks shared by the native client and the a-Shell WebAssembly reader.
use prost::Message;
use std::collections::{HashMap, HashSet};

#[derive(Clone, PartialEq, Message)]
pub struct Streaks {
    #[prost(message, repeated, tag = "1")]
    pub records: Vec<Streak>,
}

#[derive(Clone, PartialEq, Message)]
pub struct Streak {
    #[prost(int32, tag = "3")]
    pub days: i32,
    #[prost(int64, tag = "5")]
    pub restore_until: i64,
    #[prost(int32, optional, tag = "6")]
    pub remaining: Option<i32>,
    #[prost(int64, tag = "11")]
    pub active_before: i64,
    #[prost(int64, tag = "12")]
    pub end_at: i64,
    #[prost(int32, tag = "100")]
    pub kind: i32,
    #[prost(string, tag = "101")]
    pub chat: String,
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

pub(crate) fn common_owner(mut ids: impl Iterator<Item = [i64; 2]>) -> Option<i64> {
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

pub(crate) fn live_pairs(me: i64, stats: &Streaks, now: i64) -> (Vec<(i64, &Streak)>, usize) {
    collect_pairs(me, stats, |s| live(s, now))
}

pub(crate) fn live(s: &Streak, now: i64) -> bool {
    s.days >= 3 && s.end_at > now && s.active_before > 0 && s.active_before <= s.end_at
}

// The authenticated streak list covers private chats outside the current inbox page.
pub(crate) fn collect_pairs(
    me: i64,
    stats: &Streaks,
    include: impl Fn(&Streak) -> bool,
) -> (Vec<(i64, &Streak)>, usize) {
    let mut rows = HashMap::new();
    let mut skipped = 0;
    let mut conflicts = HashSet::new();
    for s in &stats.records {
        if s.kind != 1 || !include(s) {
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
