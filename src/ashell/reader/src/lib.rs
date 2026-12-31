use prost::Message;
use serde_json::{json, Value};

// This is the same decoder and identity matching code compiled into both apps.
#[path = "../../../streak-dm/src/streaks.rs"]
#[allow(dead_code)]
mod streaks;
use streaks::{collect_pairs, common_owner, live, private_ids, Streaks};

const LIMIT: usize = 4 * 1024 * 1024;

fn snapshot(bytes: &[u8], now: i64) -> Result<Value, &'static str> {
    if bytes.is_empty() || bytes.len() > LIMIT || now <= 0 {
        return Err("data");
    }
    let stats = Streaks::decode(bytes).map_err(|_| "data")?;
    if stats.records.is_empty() || stats.records.len() > 10000 {
        return Err("data");
    }
    let mut pairs = stats
        .records
        .iter()
        .filter(|s| s.kind == 1)
        .filter_map(|s| private_ids(&s.chat));
    let first = pairs.next();
    let owner = common_owner(first.into_iter().chain(pairs.clone()));
    // A single private pair does not establish which end is the signed-in user.
    // Keep its count visible but do not look up or label either member as a friend.
    let me = if let Some(id) = owner {
        id
    } else if let Some([a, b]) = first {
        if !pairs.all(|p| p == [a, b] || p == [b, a]) {
            return Err("identity");
        }
        a
    } else if stats.records.iter().any(|s| s.kind == 1) {
        return Err("identity");
    } else {
        return Ok(json!({"friends":[], "skipped":0}));
    };
    let (rows, skipped) = collect_pairs(me, &stats, |s| {
        live(s, now)
            || (s.days >= 3
                && s.end_at > 0
                && s.end_at <= now
                && s.restore_until > now
                && s.remaining.unwrap_or(0) > 0)
    });
    let friends: Vec<_> = rows.into_iter().map(|(id,s)| json!({
        "id":owner.map(|_| id.to_string()), "days":s.days, "active":s.active_before,
        "end":s.end_at, "until":s.restore_until, "remaining":s.remaining.filter(|n| *n >= 0),
        "state": if s.end_at <= now { "restore" } else if s.active_before <= now { "fading" } else { "active" }
    })).collect();
    Ok(json!({"friends":friends, "skipped":skipped}))
}

// One isolated instance per refresh. The page writes only into the input slice.
// Output stays valid until the next decode. No network, files or host imports.
#[cfg(target_arch = "wasm32")]
mod bridge {
    use super::*;
    use std::cell::RefCell;
    thread_local! {
        static INPUT: RefCell<Vec<u8>> = const { RefCell::new(Vec::new()) };
        static OUTPUT: RefCell<Vec<u8>> = const { RefCell::new(Vec::new()) };
    }
    #[no_mangle]
    pub extern "C" fn reserve(len: usize) -> *mut u8 {
        if len == 0 || len > LIMIT {
            return std::ptr::null_mut();
        }
        INPUT.with(|buf| {
            let mut b = buf.borrow_mut();
            b.resize(len, 0);
            b.as_mut_ptr()
        })
    }
    #[no_mangle]
    pub extern "C" fn decode(now: f64) -> *const u8 {
        let data = INPUT.with(|buf| snapshot(&buf.borrow(), now as i64));
        OUTPUT.with(|buf| {
            let mut b = buf.borrow_mut();
            *b = data
                .unwrap_or_else(|error| json!({"error":error}))
                .to_string()
                .into_bytes();
            b.as_ptr()
        })
    }
    #[no_mangle]
    pub extern "C" fn length() -> usize {
        OUTPUT.with(|buf| buf.borrow().len())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use streaks::Streak;
    fn streak(pair: &str, active: i64, end: i64) -> Streak {
        Streak {
            kind: 1,
            days: 7,
            chat: format!("0:1:{pair}"),
            active_before: active,
            end_at: end,
            remaining: Some(1),
            restore_until: end + 50,
            ..Default::default()
        }
    }
    fn read(records: Vec<Streak>) -> Result<Value, &'static str> {
        snapshot(&Streaks { records }.encode_to_vec(), 100)
    }
    #[test]
    fn preserves_big_ids_and_tiktok_time_boundaries() {
        let mut a = streak("1:8987654321098765432", 101, 120);
        a.days = 55;
        let b = streak("2:1", 100, 120);
        let c = streak("3:1", 90, 100);
        let mut no = streak("4:1", 88, 99);
        no.remaining = None;
        let mut group = streak("5:1", 111, 120);
        group.kind = 2;
        let s = read(vec![a.clone(), a, b, c, no, group, streak("6:1", 35, 50)]).unwrap();
        let f = s["friends"].as_array().unwrap();
        assert_eq!(f.len(), 3);
        assert_eq!(f[0]["id"], "8987654321098765432");
        for state in ["active", "fading", "restore"] {
            assert!(f.iter().any(|r| r["state"] == state));
        }
    }
    #[test]
    fn never_assigns_an_ambiguous_name() {
        let a = streak("1:2", 110, 150);
        assert!(read(vec![a.clone()]).unwrap()["friends"][0]["id"].is_null());
        assert_eq!(
            read(vec![a.clone(), streak("3:4", 110, 150)]),
            Err("identity")
        );
        let v = read(vec![a, streak("2:1", 100, 150), streak("3:1", 130, 150)]).unwrap();
        assert_eq!(v["skipped"], 1);
        assert_eq!(v["friends"][0]["id"], "3");
    }
    #[test]
    fn rejects_malformed_and_empty_data() {
        for data in [vec![], vec![0xff], vec![0x08, 1], vec![0; LIMIT + 1]] {
            assert_eq!(snapshot(&data, 100), Err("data"));
        }
    }
}
