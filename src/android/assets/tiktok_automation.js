// Port of Jon2G's tiktok_automation.js, ee50c6c (MIT).
// One bounded step per host call. No bridge, page callbacks or delayed sends.
((step, name, group, text, index) => {
    if (location.origin !== "https://www.tiktok.com" || !/^\/messages(\/|$)/.test(location.pathname))
        return "web_page";
    const visible = node => node.getClientRects().length && getComputedStyle(node).visibility !== "hidden";
    const all = (root, selector) => Array.from(root.querySelectorAll(selector)).filter(visible);
    const profile = link => {
        const url = new URL(link.href, location.href);
        return url.origin === location.origin && url.pathname.match(/^\/@([\w.]+)\/?$/)?.[1]?.toLowerCase();
    };
    const links = root => all(root, 'a[href*="/@"]');
    const matches = () => {
        const headers = all(document, '[data-e2e="chat-header"]');
        if (!headers.length) headers.push(...all(document,'[class*="DivChatHeader"],[class*="chatHeader"]'));
        if (headers.length !== 1) return false;
        const header = headers[0], profiles = links(header);
        if (!group) return profiles.length > 0 && profiles.every(a => profile(a) === name.toLowerCase());
        if (profiles.length) return false;
        const title = header.querySelector('[data-e2e="group-name"],[data-e2e="chat-title"],[class*="GroupName"],[class*="ChatTitle"]');
        const members = header.querySelector('[class*="Member"],[class*="member"],[data-e2e*="group"]');
        const label = header.innerText.trim();
        if (!members && !/\b\d+\s+members?\b/i.test(label) && header.querySelectorAll("img").length < 2) return false;
        return (title ? title.textContent.trim() : label.replace(/\s*\d+\s+members?$/i,"").trim()) === name;
    };
    const editor = () => {
        const boxes = all(document, '.DraftEditor-root [contenteditable="true"],[class*="DraftEditor-editorContainer"] [contenteditable="true"],[contenteditable="true"][role="textbox"]');
        return boxes.length === 1 ? boxes[0] : null;
    };
    if (step === "seek") {
        if (matches()) return editor() ? "ready" : "wait";
        let rows = all(document, '[data-e2e*="conversation-item"],[data-e2e*="chat-list-item"],[data-e2e="chat-item"]');
        if (!rows.length) rows = all(document, '[class*="ConversationItem"],[class*="conversation-item"],a[href*="/messages/"]');
        if (!rows.length) return "wait";
        const exact = rows.filter(row => group
            ? !links(row).length && row.innerText.split("\n")[0].trim() === name
            : links(row).some(a => profile(a) === name.toLowerCase()));
        if (exact.length > 1) return "ambiguous";
        if (exact.length) { exact[0].click(); return "opening"; }
        // Some DM rows expose only a display name. Read their headers one by one.
        let scroll = rows[0].parentElement;
        while (scroll && scroll !== document.body && scroll.scrollHeight <= scroll.clientHeight + 1)
            scroll = scroll.parentElement;
        if (index < 0) {
            if (scroll && scroll !== document.body) scroll.scrollTop = 0;
            return "scroll";
        }
        const unknown = rows.filter(row => !links(row).length);
        if (!group && index < unknown.length) { unknown[index].click(); return "next"; }
        if (!scroll || scroll === document.body || scroll.scrollTop + scroll.clientHeight >= scroll.scrollHeight - 1)
            return "missing";
        scroll.scrollTop += Math.max(1, Math.floor(scroll.clientHeight * .85));
        return "scroll";
    }
    if (!matches()) return "web_chat";
    const box = editor();
    if (!box || !text) return "web_editor";
    const value = () => box.innerText.replace(/\r\n/g,"\n").replace(/\u00a0/g," ");
    if (step === "type") {
        if (value().trim()) return "web_draft";
        box.focus();
        if (document.activeElement !== box || !matches()) return "web_chat";
        const data = new DataTransfer();
        data.setData("text/plain", text);
        const paste = new ClipboardEvent("paste",{clipboardData:data,bubbles:true,cancelable:true});
        if (box.dispatchEvent(paste) && !value().trim()) document.execCommand("insertText",false,text);
        return "typed";
    }
    if (step !== "submit" || value() !== text.replace(/\u00a0/g," ")) return "web_editor";
    if (box !== document.activeElement || !matches()) return "web_chat";
    // Never click and press Enter. A single dispatch is followed by native readback.
    box.dispatchEvent(new KeyboardEvent("keydown", {
        key:"Enter", code:"Enter", keyCode:13, which:13, bubbles:true, cancelable:true
    }));
    return "submitted";
})
