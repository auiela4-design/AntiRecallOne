(function () {
  "use strict";

  var STRICT_RECALL_CN = /^(?:["“'「『]?[^"”'」』\r\n]{1,28}["”'」』]?\s*)?(?:撤回了一条(?:消息|拍一拍)|已撤回一条消息)(?:\s*[，,（(]?\s*(?:重新编辑|可重新编辑|查看)[）)]?)?[。.]?$/i;
  var STRICT_RECALL_EN = /^(?:You|["']?[^"'\r\n]{1,28}["']?)\s+(?:recalled|withdrew)\s+a\s+message(?:\s*[.,]?\s*\(?Re-?edit\)?)?[.]?$/i;
  var CONVERSATIONAL_REJECT = /[？?！!]|(刚才|刚刚|是不是|为什么|怎么|哈哈|测试|谁撤回|干嘛|什么意思)/i;
  var TIMESTAMP_NOISE = /^(?:(?:今天|昨天|前天|星期[一二三四五六日天]|周[一二三四五六日天]|\d{4}[-/年]\d{1,2}[-/月]\d{1,2}日?|\d{1,2}[-/月]\d{1,2}日?)\s*)?(?:上午|下午|凌晨|晚上|中午)?\s*\d{1,2}:\d{2}(?::\d{2})?$/;
  var SELF_RECALL_REGEX = /^(你|您|我|You)\s*(撤回了一条消息|撤回了一条拍一拍|recalled a message|withdrew a message)/i;
  var COMMENT_NOISE = ["条评论", "有爱评论", "善语结善缘", "发条评论", "大家都在搜"];

  function isRecallNotice(text) {
    if (!text) return false;
    var t = text.trim();
    if (t.length < 6 || t.length > 68) return false;
    if (t.indexOf("\n") !== -1 || t.indexOf("\r") !== -1) return false;
    if (CONVERSATIONAL_REJECT.test(t)) return false;
    return STRICT_RECALL_CN.test(t) || STRICT_RECALL_EN.test(t);
  }

  function isTimestampOrNoise(text) {
    if (!text) return true;
    var t = text.trim();
    if (!t) return true;
    return TIMESTAMP_NOISE.test(t);
  }

  var CACHE_TTL_MS = 4 * 60 * 1000;
  var recentBubbles = []; // { text, imgSrc, ts }
  var nodeCache = new WeakMap();
  var processedNoticeNodes = new WeakSet();
  var captureSelf = false;

  if (typeof chrome !== "undefined" && chrome.storage && chrome.storage.local) {
    chrome.storage.local.get({ aro_capture_self: false }, function (res) {
      captureSelf = !!res.aro_capture_self;
    });
    chrome.storage.onChanged.addListener(function (changes) {
      if (changes.aro_capture_self) {
        captureSelf = !!changes.aro_capture_self.newValue;
      }
    });
  }

  function isCommentNoise(text) {
    if (!text) return false;
    for (var i = 0; i < COMMENT_NOISE.length; i++) {
      if (text.indexOf(COMMENT_NOISE[i]) !== -1) return true;
    }
    return false;
  }

  function pruneCache() {
    var now = Date.now();
    recentBubbles = recentBubbles.filter(function (item) {
      return now - item.ts <= CACHE_TTL_MS;
    });
    if (recentBubbles.length > 120) {
      recentBubbles = recentBubbles.slice(recentBubbles.length - 120);
    }
  }

  function extractNodePayload(el) {
    if (!el || el.nodeType !== 1) return null;
    if (el.classList && el.classList.contains("aro-recalled-card")) return null;
    var text = (el.innerText || el.textContent || "").trim();
    if (text.length > 600) return null;
    if (isCommentNoise(text)) return null;

    var img = el.querySelector ? el.querySelector("img") : null;
    var imgSrc = img && img.src && img.src.indexOf("avatar") === -1 ? img.src : "";

    if (!text && !imgSrc) return null;
    return { text: text, imgSrc: imgSrc, ts: Date.now() };
  }

  function recordCandidate(el) {
    var payload = extractNodePayload(el);
    if (!payload) return;
    if (isRecallNotice(payload.text)) return;
    if (!payload.imgSrc && isTimestampOrNoise(payload.text)) return;

    nodeCache.set(el, payload);
    pruneCache();

    // Avoid duplicate consecutive entries
    var last = recentBubbles.length > 0 ? recentBubbles[recentBubbles.length - 1] : null;
    if (last && last.text === payload.text && last.imgSrc === payload.imgSrc) return;
    recentBubbles.push(payload);
  }

  function saveRecalledRecord(noticeText, originalPayload) {
    if (typeof chrome === "undefined" || !chrome.storage || !chrome.storage.local) return;
    var rec = {
      id: Date.now() + "_" + Math.random().toString(36).slice(2, 8),
      notice: noticeText,
      content: (originalPayload && originalPayload.text) || "[图片消息]",
      imgSrc: (originalPayload && originalPayload.imgSrc) || "",
      pageTitle: document.title || "抖音网页版",
      time: Date.now()
    };

    chrome.storage.local.get({ aro_records: [] }, function (res) {
      var list = Array.isArray(res.aro_records) ? res.aro_records : [];
      list.unshift(rec);
      if (list.length > 200) list = list.slice(0, 200);
      chrome.storage.local.set({ aro_records: list });
    });
  }

  function injectRestoredCard(noticeEl, originalPayload) {
    if (!noticeEl || !noticeEl.parentElement) return;
    if (noticeEl.parentElement.querySelector(".aro-recalled-card")) return;

    var card = document.createElement("div");
    card.className = "aro-recalled-card";

    var badge = document.createElement("span");
    badge.className = "aro-recalled-badge";
    badge.textContent = "已撤回 · 原文保留";
    card.appendChild(badge);

    var textSpan = document.createElement("span");
    textSpan.textContent =
      (originalPayload && originalPayload.text) ||
      "已拦截撤回（原消息未在当前会话缓存窗口内）";
    card.appendChild(textSpan);

    if (originalPayload && originalPayload.imgSrc) {
      var img = document.createElement("img");
      img.className = "aro-recalled-img";
      img.src = originalPayload.imgSrc;
      img.alt = "已撤回图片";
      card.appendChild(img);
    }

    noticeEl.parentElement.appendChild(card);
  }

  function handlePotentialRecall(el, removedPayloads) {
    if (!el || el.nodeType !== 1 || processedNoticeNodes.has(el)) return;
    var text = (el.innerText || el.textContent || "").trim();
    if (!isRecallNotice(text)) return;

    if (SELF_RECALL_REGEX.test(text) && !captureSelf) {
      processedNoticeNodes.add(el);
      return;
    }

    processedNoticeNodes.add(el);

    var original = null;
    if (removedPayloads && removedPayloads.length > 0) {
      original = removedPayloads[removedPayloads.length - 1];
    } else if (nodeCache.has(el)) {
      original = nodeCache.get(el);
    } else {
      pruneCache();
      if (recentBubbles.length > 0) {
        original = recentBubbles.pop();
      }
    }

    injectRestoredCard(el, original);
    saveRecalledRecord(text, original);
  }

  function scanVisibleChatNodes() {
    var candidates = document.querySelectorAll("[class*='message'], [class*='msg'], [class*='chat'] li, [role='listitem']");
    for (var i = 0; i < candidates.length; i++) {
      recordCandidate(candidates[i]);
    }
  }

  var observer = new MutationObserver(function (mutations) {
    var removedPayloads = [];
    for (var i = 0; i < mutations.length; i++) {
      var m = mutations[i];

      if (m.removedNodes && m.removedNodes.length > 0) {
        for (var r = 0; r < m.removedNodes.length; r++) {
          var rn = m.removedNodes[r];
          var cached = rn.nodeType === 1 ? (nodeCache.get(rn) || extractNodePayload(rn)) : null;
          if (cached && !isRecallNotice(cached.text) && (cached.imgSrc || !isTimestampOrNoise(cached.text))) {
            removedPayloads.push(cached);
          }
        }
      }

      if (m.addedNodes && m.addedNodes.length > 0) {
        for (var a = 0; a < m.addedNodes.length; a++) {
          var an = m.addedNodes[a];
          if (an.nodeType !== 1) continue;
          var t = (an.innerText || an.textContent || "").trim();
          if (isRecallNotice(t)) {
            handlePotentialRecall(an, removedPayloads);
          } else {
            recordCandidate(an);
          }
        }
      }

      if (m.type === "characterData" && m.target && m.target.parentElement) {
        var parent = m.target.parentElement;
        var pt = (parent.innerText || parent.textContent || "").trim();
        if (isRecallNotice(pt)) {
          handlePotentialRecall(parent, removedPayloads);
        }
      }
    }
  });

  if (document.body) {
    scanVisibleChatNodes();
    observer.observe(document.body, {
      childList: true,
      subtree: true,
      characterData: true
    });
  }
})();
