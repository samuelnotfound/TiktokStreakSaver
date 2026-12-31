# Streak Saver for a-Shell

View your TikTok streaks in a-Shell or a-Shell mini on iPhone. No separate IPA, signing certificate or computer is needed. This first version is **read-only**. It shows private streaks, days, remaining restores and deadlines. It cannot read your messages, send messages, spend a restore or schedule a run.

<p align="center">
  <img src="screens/Welcome.png" width="260" alt="Launch screen with import and preview choices"/>
  <img src="screens/Home.png" width="260" alt="Sample dashboard with streak counts and longest streaks"/>
</p>

## Install

1. Open [a-Shell](https://apps.apple.com/app/a-shell/id1473805438) or [a-Shell mini](https://apps.apple.com/app/a-shell-mini/id1543537943).
2. Start in **Documents**. If the prompt says `[~]$`, run `cd Documents`. If it already says `[Documents]$`, skip this step.
3. Review the [installer](install.py). Run each command **separately**, pressing Return after each. Stop if a command reports an error.

Download the installer.

```sh
curl -fL -o install-streaksaver.py https://raw.githubusercontent.com/samuelnotfound/TiktokStreakSaver/a-shell/src/ashell/install.py
```

Install the files.

```sh
python3 install-streaksaver.py
```

After you see **Installed**, open Streak Saver.

```sh
streaksaver
```

If a-Shell cannot find the new command, run `python3 bin/streaksaver` from Documents. If curl reports that it cannot resolve the host `python3`, check that you ran the commands on separate lines.

Tap **Explore sample streaks** to try the interface offline. To open it again, type `streaksaver`.

### Open from an iPhone Shortcut

1. First run `streaksaver` in the same a-Shell app you used to install it.
2. In Shortcuts, add a **URL** action. Enter `ashellmini://streaksaver` for a-Shell mini or `ashellplus://streaksaver` for the full app.
3. Add **Open URLs** below it and select the URL from step 2. Run the shortcut with the phone unlocked. You can add it to the Home Screen.

This uses [a-Shell’s URL handler](https://github.com/holzschu/a-shell/blob/master/a-Shell/SceneDelegate.swift) to open the command directly. Replace any previous **Execute Command** action so the shortcut launches Streak Saver only once. Keep a-Shell in the foreground while using the interface.

The installer checks all seven app files against their SHA-256 hashes before updating the command. Repeat the download and install steps to update. To uninstall, first use **Forget saved session** if you saved one, then remove the `streaksaver` launcher in `~/Documents/bin`, its `~/Documents/.streak-saver` folder and the installer you downloaded.

## Using your own data

- **Import from TikTok** accepts the `sessionid` value of an existing TikTok session you own. Enter it only in the masked field on your phone. Keep it private like a password. Never paste it in a command, message, screenshot or bug report. Leave out the `sessionid=` prefix. There is no automatic sign-in or transfer from Safari or the native app.
- **Open a streak file** accepts a raw TikTok streak-list protobuf response up to 4 MB. The file stays in the browser. Refreshing a file recalculates the status from the same data. It cannot fetch newer streaks.
- **Friends** groups streaks by status. Tap a friend to see dates in local time. A single conversation may appear as **Private chat** if the data doesn’t establish which person is you. If public lookup fails, the last digits of the friend’s ID remain visible. The profile circles show initials.
- **Settings → Disconnect TikTok** clears the connection. **End session** stops the local server. The server expires after 15 minutes without a refresh. Closing the view alone may leave the process suspended until iOS resumes it.

## Remember this iPhone

**Remember on this iPhone** is off by default. If a-Shell can access iOS Keychain, you can turn it on when importing. Streak Saver saves one session after the streak reader accepts the response. Open Streak Saver again and tap **Reconnect to TikTok** to check your streaks. TikTok can still expire the session.

**Disconnect TikTok** and **End session** leave a saved login available for next time. Choose **Forget saved session** on the welcome screen or in Settings to delete it and disconnect this view. If removal fails, unlock the device and retry. Removing a saved session does not sign you out of TikTok.

## Privacy and limitations

The interface runs in a-Shell’s built-in browser. Python listens on the loopback address of this device at a random port with a private path. Keep that address private. The session value is passed locally to Python. Python uses it only for an HTTPS read of the streak list at `api-va.tiktokv.com`. Public username lookups contact `www.tiktok.com` without cookies. Streak Saver keeps streaks in memory. It never writes a session to a file or browser storage.

If you opt in, the [Keychain adapter](session_keychain.py) asks iOS to keep the session on this device, available only while unlocked, without iCloud sync. Other scripts running in a-Shell may have access to the same Keychain items. A session can grant wider account access. Use this feature only in an a-Shell environment you trust. If Keychain access is unavailable, a new import stays in memory only. An unavailable Keychain can still contain a previous save.

The [Rust reader](reader/src/lib.rs) runs as WebAssembly in the local page. It shares the [protobuf definitions and chat matching](../streak-dm/src/streaks.rs) with the native apps. It skips ambiguous records. TikTok can change the unofficial endpoint, reject a session or return incomplete data.

Automated tests use synthetic responses. The interface has been checked in desktop WebKit and Chromium at phone sizes. Keychain tests use a stand-in. Real iPhone execution, Keychain access and import from a live TikTok account still need device verification.

## Development

From the repository root, use Python 3.10+, Node.js, Rust and Python Playwright with WebKit and Chromium installed.

```sh
rustup target add wasm32-unknown-unknown
cargo test --locked --manifest-path src/streak-dm/Cargo.toml
cargo test --locked --manifest-path src/ashell/reader/Cargo.toml
cargo build --locked --release --target wasm32-unknown-unknown --manifest-path src/ashell/reader/Cargo.toml
cp src/ashell/reader/target/wasm32-unknown-unknown/release/streak_reader.wasm src/ashell/web/reader.wasm
node src/ashell/tests/reader.mjs
python3 src/ashell/install.py --update-hashes
python3 -m unittest discover -s src/ashell/tests
python3 src/ashell/tests/browser.py
python3 src/ashell/tests/keychain_ui.py
python3 src/ashell/streaksaver.py
```
