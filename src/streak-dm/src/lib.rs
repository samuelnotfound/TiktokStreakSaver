mod activity;
mod inbox;
mod proto;

use inbox::{Chat, Inbox, Result};
use proto::MessageBody;
use std::{
    ffi::{c_char, CStr, CString},
    panic::{catch_unwind, AssertUnwindSafe},
    ptr,
    time::Duration,
};
use tokio::{
    runtime::{Builder, Runtime},
    time::timeout,
};

// A run owns one handle. Calls are serialized on a worker by both mobile clients.
// Responses belong to the handle and remain valid until its next call.
struct Session {
    rt: Runtime,
    api: Inbox,
    ready: bool,
    prepared: Option<(Chat, Vec<MessageBody>, bool)>,
    output: CString,
}
unsafe fn input<'a>(value: *const c_char) -> Result<&'a str> {
    if value.is_null() {
        return Err("invalid");
    }
    CStr::from_ptr(value).to_str().map_err(|_| "invalid")
}

#[no_mangle]
unsafe extern "C" fn streak_open(cookie: *const c_char) -> *mut Session {
    catch_unwind(|| {
        let api = Inbox::new(input(cookie).ok()?).ok()?;
        let rt = Builder::new_current_thread().enable_all().build().ok()?;
        Some(Box::into_raw(Box::new(Session {
            rt,
            api,
            ready: false,
            prepared: None,
            output: CString::default(),
        })))
    })
    .ok()
    .flatten()
    .unwrap_or(ptr::null_mut())
}

unsafe fn call(
    handle: *mut Session,
    f: impl FnOnce(&mut Session) -> Result<String>,
) -> *const c_char {
    catch_unwind(AssertUnwindSafe(|| {
        let Some(s) = handle.as_mut() else {
            return ptr::null();
        };
        let value = f(s).unwrap_or_else(str::to_string);
        s.output = CString::new(value).unwrap_or_default();
        s.output.as_ptr()
    }))
    .unwrap_or(ptr::null())
}

#[no_mangle]
unsafe extern "C" fn streak_counts(handle: *mut Session, ids: *const c_char) -> *const c_char {
    call(handle, |s| {
        s.prepared = None;
        let saved = input(ids)?;
        s.rt.block_on(s.api.counts(saved))
    })
}

#[no_mangle]
unsafe extern "C" fn streak_directory(handle: *mut Session) -> *const c_char {
    call(handle, |s| {
        s.prepared = None;
        s.rt.block_on(async {
            timeout(Duration::from_secs(55), async {
                s.ready = false;
                s.api.discover().await
            })
            .await
            .map_err(|_| "incomplete")?
        })
    })
}

#[no_mangle]
unsafe extern "C" fn streak_profile(
    handle: *mut Session,
    name: *const c_char,
    fallback: i32,
) -> *const c_char {
    call(handle, |s| {
        s.prepared = None;
        let name = input(name)?;
        s.rt.block_on(async {
            timeout(
                Duration::from_secs(14),
                s.api.friend_profile(name, fallback == 1),
            )
            .await
            .map_err(|_| "network")?
        })
    })
}

#[no_mangle]
unsafe extern "C" fn streak_prepare(
    handle: *mut Session,
    name: *const c_char,
    pin: *const c_char,
    group: i32,
    midnight: i64,
    mode: i32,
    saved_dm: *const c_char,
) -> *const c_char {
    call(handle, |s| {
        s.prepared = None;
        let (name, pin) = (input(name)?, input(pin)?);
        let read_only = mode == 1;
        let allow_partial = mode == 2 && group == 0;
        let restore_only = mode == 3;
        if !(0..=3).contains(&mode) || (restore_only && group != 0) {
            return Err("invalid");
        }
        s.rt.block_on(async {
            timeout(Duration::from_secs(50), async {
                let saved = input(saved_dm)?;
                if group == 0 && (read_only || allow_partial) && !saved.is_empty() {
                    if let Some((chat, rows, handle, complete)) = s
                        .api
                        .direct_dm(name, pin, saved, midnight, read_only)
                        .await?
                    {
                        let activity = s.api.activity(&chat, &rows);
                        let mut output = format!("ok|{pin}|{handle}|{activity}");
                        s.api
                            .append_dm(&mut output, &chat, saved, &rows, complete, midnight);
                        if !read_only {
                            s.prepared = Some((chat, rows, false));
                        }
                        return Ok(output);
                    }
                }
                let resolved = async {
                    if !s.ready {
                        s.api.load().await.map_err(|err| {
                            if err == "incomplete" {
                                "unavailable"
                            } else {
                                err
                            }
                        })?;
                        s.ready = true;
                    }
                    // The pinned numeric ID and current inbox membership verify the peer.
                    // Refresh cosmetic handle changes on import, outside the fast send path.
                    s.api
                        .resolve_with_names(name, pin, group != 0, !restore_only)
                        .await
                }
                .await;
                let (chat, id, h) = match resolved {
                    Ok(found) => found,
                    Err(err) if read_only && group == 0 && !pin.is_empty() => {
                        return s.api.recover_activity(name, pin, midnight, err).await
                    }
                    Err(err) if allow_partial && !pin.is_empty() => {
                        let (chat, before) = s.api.recover_friend(name, pin, err, midnight).await?;
                        let activity = s.api.activity(&chat, &before);
                        s.prepared = Some((chat, before, false));
                        return Ok(format!("ok|{pin}|{name}|{activity}"));
                    }
                    Err(err) => return Err(err),
                };
                if restore_only {
                    // Restore requires current inbox membership and never authorizes a message.
                    let dm = s.api.saved_dm(&chat, &id).ok_or("account")?;
                    let activity = s.api.activity(&chat, &[]);
                    s.prepared = Some((chat, Vec::new(), true));
                    return Ok(format!("ok|{id}|{h}|{activity}|{dm}|0"));
                }
                let (mut before, complete) =
                    match s.api.history(&chat, midnight, read_only, None).await {
                        Ok((rows, complete)) if !rows.is_empty() || !read_only => (rows, complete),
                        Err("partial" | "network" | "incomplete") if allow_partial => {
                            (Vec::new(), false)
                        }
                        result if read_only && !matches!(result, Err("login" | "rejected")) => {
                            if let Some(snapshot) = s.api.display_fallback(&chat, midnight) {
                                return Ok(format!("ok|{id}|{h}|{snapshot}"));
                            }
                            match result {
                                Ok(_) => return Err("incomplete"),
                                Err(e) => return Err(e),
                            }
                        }
                        result => result?,
                    };
                if allow_partial {
                    s.api.include_recent(&chat, &mut before, midnight)?;
                }
                if group != 0 && ((!read_only && !complete) || !activity::can_check_group(&chat, &before)) {
                    return Err("incomplete");
                }
                let activity = s.api.activity(&chat, &before);
                let mut output = format!("ok|{id}|{h}|{activity}");
                if let Some(dm) = s.api.saved_dm(&chat, &id) {
                    s.api.append_dm(&mut output, &chat, &dm, &before, complete, midnight);
                }
                if !read_only {
                    s.prepared = Some((chat, before, false));
                }
                Ok(output)
            })
            .await
            .map_err(|_| "incomplete")?
        })
    })
}

#[no_mangle]
unsafe extern "C" fn streak_send(handle: *mut Session, message: *const c_char) -> *const c_char {
    call(handle, |s| {
        let (chat, before, restore_only) = s.prepared.take().ok_or("missing")?;
        if restore_only {
            return Err("invalid");
        }
        let text = input(message)?;
        s.rt.block_on(async {
            timeout(Duration::from_secs(36), s.api.send(chat, before, text))
                .await
                .map_err(|_| "unconfirmed")?
        })?;
        Ok("ok".into())
    })
}

// WebView replaces only the write. Reserve the verified conversation before
// opening it, and consume it on readback. Neither call sends an API message.
#[cfg(any(target_os = "android", test))]
#[no_mangle]
unsafe extern "C" fn streak_web_target(handle: *mut Session) -> *const c_char {
    call(handle, |s| {
        let (chat, _, false) = s.prepared.as_ref().ok_or("missing")? else {
            return Err("invalid");
        };
        let target = s.rt.block_on(async {
            timeout(Duration::from_secs(12), s.api.web_target(chat))
                .await
                .map_err(|_| "network")?
        })?;
        Ok(format!("ok|{target}"))
    })
}

#[cfg(any(target_os = "android", test))]
#[no_mangle]
unsafe extern "C" fn streak_confirm_web(
    handle: *mut Session,
    message: *const c_char,
    started: i64,
) -> *const c_char {
    call(handle, |s| {
        let (chat, before, false) = s.prepared.take().ok_or("missing")? else {
            return Err("invalid");
        };
        let text = input(message)?;
        s.rt.block_on(async {
            timeout(
                Duration::from_secs(22),
                s.api.confirm_web(&chat, &before, text, started),
            )
            .await
            .map_err(|_| "unconfirmed")?
        })?;
        Ok("ok".into())
    })
}

#[no_mangle]
unsafe extern "C" fn streak_restore(handle: *mut Session, peer: i64, end: i64) -> *const c_char {
    call(handle, |s| {
        let (chat, _, _) = s.prepared.take().ok_or("missing")?;
        s.rt.block_on(async {
            timeout(Duration::from_secs(36), s.api.restore(chat, peer, end))
                .await
                .map_err(|_| "unconfirmed")?
        })
    })
}

#[no_mangle]
unsafe extern "C" fn streak_close(handle: *mut Session) {
    if !handle.is_null() {
        drop(Box::from_raw(handle));
    }
}
