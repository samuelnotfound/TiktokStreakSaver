use crate::inbox::Chat;
use crate::proto::MessageBody;
use prost::Message;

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

// A missing or mismatched page is not evidence that a group was quiet.
pub fn can_check_group(chat: &Chat, rows: &[MessageBody]) -> bool {
    !rows.is_empty()
        && rows.iter().all(|row| {
            row.conversation_id == chat.conversation_id
                && row.conversation_short_id == chat.conversation_short_id
                && row.conversation_type == chat.conversation_type
                && row.create_time > 0
                && row.server_message_id > 0
                && row.status == 0
                && (row.message_type >= 1000 || (row.message_type > 0 && row.sender > 0))
        })
}

// If TikTok only returned part of today, older outgoing messages may be hidden.
pub fn covers_today(chat: &Chat, rows: &[MessageBody], owner: Option<i64>, midnight: i64) -> bool {
    rows.iter().any(|row| {
        let t = if row.create_time > 100_000_000_000 {
            row.create_time / 1000
        } else {
            row.create_time
        };
        row.conversation_id == chat.conversation_id
            && row.conversation_type == chat.conversation_type
            && row.conversation_short_id == chat.conversation_short_id
            && t > 0
            && (t < midnight
                || (row.status == 0
                    && row.server_message_id > 0
                    && row.sender > 0
                    && (1..1000).contains(&row.message_type)
                    && Some(row.sender) == owner))
    })
}

// Incoming messages prove that a friend wrote, but cannot authorize a new send.
pub fn usable_page(
    chat: &Chat,
    rows: &[MessageBody],
    owner: Option<i64>,
    midnight: i64,
    read_only: bool,
) -> bool {
    covers_today(chat, rows, owner, midnight)
        || (read_only && observed_today(chat, rows, owner, midnight))
}

pub fn day_known(chat: &Chat, rows: &[MessageBody], owner: Option<i64>, midnight: i64) -> bool {
    let Some(ids) = crate::inbox::private_ids(&chat.conversation_id) else {
        return false;
    };
    let Some(me) = owner.filter(|id| ids.contains(id)) else {
        return false;
    };
    let (mut mine, mut theirs) = (false, false);
    for row in rows {
        if row.conversation_id != chat.conversation_id
            || row.conversation_type != 1
            || row.conversation_short_id != chat.conversation_short_id
            || row.server_message_id <= 0
            || row.status != 0
            || !ids.contains(&row.sender)
            || !(1..1000).contains(&row.message_type)
            || row.create_time <= 0
        {
            continue;
        }
        let t = if row.create_time > 100_000_000_000 {
            row.create_time / 1000
        } else {
            row.create_time
        };
        if t < midnight {
            return true;
        }
        if t >= midnight + 26 * 3600 {
            continue;
        }
        if row.sender == me {
            mine = true;
        } else {
            theirs = true;
        }
    }
    mine && theirs
}

pub fn observed_today(
    chat: &Chat,
    rows: &[MessageBody],
    owner: Option<i64>,
    midnight: i64,
) -> bool {
    let private = chat.conversation_type == 1;
    let members = crate::inbox::private_ids(&chat.conversation_id);
    rows.iter().any(|m| {
        let t = if m.create_time > 100_000_000_000 {
            m.create_time / 1000
        } else {
            m.create_time
        };
        m.conversation_id == chat.conversation_id
            && m.conversation_type == chat.conversation_type
            && m.conversation_short_id == chat.conversation_short_id
            && m.server_message_id > 0
            && m.sender > 0
            && m.status == 0
            && (1..1000).contains(&m.message_type)
            && t >= midnight
            && t < midnight + 26 * 3600
            && (!private
                || members.is_some_and(|pair| {
                    pair.contains(&m.sender) && owner.is_some_and(|id| pair.contains(&id))
                }))
    })
}

// Only messages from this verified pair count. A timestamp from before
// yesterday is needed to distinguish a missing reply from a truncated page.
pub fn before_today(chat: &Chat, owner: Option<i64>, rows: &[MessageBody], midnight: i64) -> Option<(i64, i64, i64)> {
    let ids = crate::inbox::private_ids(&chat.conversation_id)?;
    let me = owner.filter(|id| ids.contains(id))?;
    let (mut oldest, mut mine, mut theirs) = (midnight, 0, 0);
    for row in rows {
        if row.conversation_id != chat.conversation_id || row.conversation_type != 1
            || row.conversation_short_id != chat.conversation_short_id || row.status != 0
            || row.server_message_id <= 0 || !(1..1000).contains(&row.message_type)
            || !ids.contains(&row.sender) || row.create_time <= 0 { continue; }
        let t = if row.create_time > 100_000_000_000 { row.create_time / 1000 } else { row.create_time };
        if t >= midnight { continue; }
        oldest = oldest.min(t);
        if row.sender == me { mine = mine.max(t); } else { theirs = theirs.max(t); }
    }
    (oldest < midnight).then_some((oldest, mine, theirs))
}

pub fn summary(
    chat: &Chat,
    owner: Option<i64>,
    rows: &[MessageBody],
    stats: Option<&Streaks>,
) -> String {
    let mut mine = 0;
    let mut theirs = 0;
    let mut last = 0;
    let members = crate::inbox::private_ids(&chat.conversation_id);
    for row in rows {
        if row.conversation_id != chat.conversation_id
            || row.conversation_short_id != chat.conversation_short_id
            || row.conversation_type != chat.conversation_type
            || row.sender <= 0
            || (chat.conversation_type == 1
                && !members.is_some_and(|ids| {
                    ids.contains(&row.sender) && owner.is_some_and(|me| ids.contains(&me))
                }))
            || row.server_message_id <= 0
            || row.status != 0
            || !(1..1000).contains(&row.message_type)
        {
            continue;
        }
        let t = if row.create_time > 100_000_000_000 {
            row.create_time / 1000
        } else {
            row.create_time
        };
        last = last.max(t);
        if owner == Some(row.sender) {
            mine = mine.max(t)
        } else if owner.is_some() {
            theirs = theirs.max(t)
        }
    }
    let mut snapshot = format!("{mine}|{theirs}|{last}");
    if let Some(streak) = stats.and_then(|s| {
        s.records.iter().find(|r| {
            r.kind == chat.conversation_type
                && r.days >= 3
                && (r.chat == chat.conversation_id
                    || (r.kind == 1 && crate::inbox::same_chat(&r.chat, &chat.conversation_id)))
        })
    }) {
        snapshot.push_str(&format!(
            "|{}|{}|{}|{}|{}",
            streak.days,
            streak.active_before,
            streak.end_at,
            streak.restore_until,
            streak.remaining.unwrap_or(-1)
        ));
    } else {
        snapshot.push_str(if stats.is_some() {
            "|0|0|0|0|-1"
        } else {
            "|-1|0|0|0|-1"
        });
    }
    snapshot
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn previous_day_excludes_today_system_notices_and_other_chats() {
        let c = Chat { conversation_id: "0:1:11:22".into(), conversation_short_id: 9,
            conversation_type: 1, ..Default::default() };
        let row = MessageBody { conversation_type: 1, conversation_id: c.conversation_id.clone(),
            conversation_short_id: 9, create_time: 1_800_000_000_000, sender: 11,
            message_type: 7, server_message_id: 1, ..Default::default() };
        let rows = vec![row.clone(),
            MessageBody { sender: 22, create_time: 1_800_000_100, ..row.clone() },
            MessageBody { sender: 22, create_time: 1_799_900_000, ..row.clone() },
            MessageBody { sender: 22, message_type: 1001, ..row.clone() },
            MessageBody { sender: 22, conversation_short_id: 10, ..row }];
        assert_eq!(before_today(&c, Some(11), &rows, 1_800_000_100), Some((1_799_900_000, 1_800_000_000, 1_799_900_000)));
        assert_eq!(before_today(&c, None, &rows, 1_800_000_100), None);
    }

    #[test]
    fn inbox_activity_requires_matching_chat_sender_and_local_day() {
        let c = Chat {
            conversation_id: "0:1:11:22".into(),
            conversation_short_id: 9,
            conversation_type: 1,
            ..Default::default()
        };
        let start = 1_800_000_000;
        let msg = MessageBody {
            conversation_id: c.conversation_id.clone(),
            conversation_short_id: 9,
            conversation_type: 1,
            sender: 22,
            create_time: (start + 10) * 1000,
            server_message_id: 6,
            message_type: 7,
            ..Default::default()
        };
        let observed = |m: MessageBody| observed_today(&c, &[m], Some(11), start);
        assert!(observed(msg.clone()));
        assert!(!observed(MessageBody {
            sender: 88,
            ..msg.clone()
        }));
        assert!(!observed(MessageBody {
            conversation_short_id: 7,
            ..msg.clone()
        }));
        assert!(!observed(MessageBody {
            create_time: start - 1,
            ..msg.clone()
        }));
        assert!(!observed(MessageBody {
            message_type: 10001,
            ..msg.clone()
        }));
        assert!(!observed_today(&c, &[], Some(11), start));
        assert!(usable_page(
            &c,
            std::slice::from_ref(&msg),
            Some(11),
            start,
            true
        ));
        assert!(!usable_page(&c, &[msg], Some(11), start, false));
    }
    #[test]
    fn incomplete_history_cannot_mark_a_group_idle() {
        let c = Chat {
            conversation_type: 2,
            conversation_short_id: 10,
            ..Default::default()
        };
        let m = MessageBody {
            conversation_type: 2,
            conversation_short_id: 10,
            create_time: 1_800_000_001,
            sender: 32,
            message_type: 7,
            server_message_id: 50,
            ..Default::default()
        };
        assert!(!can_check_group(&c, &[]));
        let dm = Chat {
            conversation_type: 1,
            ..c.clone()
        };
        let incoming = MessageBody {
            conversation_type: 1,
            ..m.clone()
        };
        assert!(!covers_today(
            &dm,
            std::slice::from_ref(&incoming),
            Some(45),
            1_800_000_000
        ));
        assert!(covers_today(
            &dm,
            std::slice::from_ref(&incoming),
            Some(32),
            1_800_000_000
        ));
        assert!(covers_today(&dm, &[incoming], Some(45), 1_800_000_002));
        assert!(can_check_group(&c, std::slice::from_ref(&m)));
        assert!(!can_check_group(
            &c,
            &[MessageBody {
                create_time: 0,
                ..m.clone()
            }]
        ));
        assert!(!can_check_group(
            &c,
            &[MessageBody {
                conversation_short_id: 11,
                ..m
            }]
        ));
    }

    #[test]
    fn separates_replies_from_system_notes_and_other_chats() {
        let c = Chat {
            conversation_id: "0:1:11:22".into(),
            conversation_short_id: 3,
            conversation_type: 1,
            ..Default::default()
        };
        let m = MessageBody {
            conversation_id: c.conversation_id.clone(),
            conversation_short_id: 3,
            conversation_type: 1,
            sender: 11,
            server_message_id: 2,
            message_type: 7,
            create_time: 1_800_000_001_000,
            ..Default::default()
        };
        let mut rows = vec![
            m.clone(),
            MessageBody {
                sender: 22,
                create_time: 1_800_000_002,
                ..m.clone()
            },
        ];
        rows.push(MessageBody {
            message_type: 10001,
            create_time: 1_800_000_003,
            ..m.clone()
        });
        rows.push(MessageBody {
            conversation_short_id: 4,
            create_time: 1_800_000_004,
            ..m.clone()
        });
        rows.push(MessageBody {
            sender: 33,
            create_time: 1_800_000_006,
            ..m.clone()
        });
        rows.push(MessageBody {
            status: 1,
            create_time: 1_800_000_005,
            ..m
        });
        assert_eq!(
            summary(&c, Some(11), &rows, None),
            "1800000001|1800000002|1800000002|-1|0|0|0|-1"
        );
        let stats = Streaks {
            records: vec![Streak {
                chat: c.conversation_id.clone(),
                kind: 1,
                days: 44,
                active_before: 2,
                end_at: 3,
                restore_until: 4,
                remaining: Some(0),
            }],
        };
        assert!(summary(&c, Some(11), &rows, Some(&stats)).ends_with("|44|2|3|4|0"));
    }
}
