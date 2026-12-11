(function () {
  "use strict";

  var listEl = document.getElementById("recordList");
  var countEl = document.getElementById("countBadge");
  var chkSelf = document.getElementById("chkSelf");
  var btnClear = document.getElementById("btnClear");

  function formatTime(ms) {
    var d = new Date(ms);
    var pad = function (n) { return n < 10 ? "0" + n : "" + n; };
    return pad(d.getMonth() + 1) + "-" + pad(d.getDate()) + " " +
      pad(d.getHours()) + ":" + pad(d.getMinutes()) + ":" + pad(d.getSeconds());
  }

  function render(records) {
    listEl.innerHTML = "";
    countEl.textContent = records.length + " 条撤回";

    if (!records.length) {
      var empty = document.createElement("div");
      empty.className = "empty";
      empty.textContent = "暂无已撤回的抖音网页版私信记录。打开 douyin.com 私信窗口后自动在本地监听。";
      listEl.appendChild(empty);
      return;
    }

    records.forEach(function (r) {
      var card = document.createElement("div");
      card.className = "item";

      var meta = document.createElement("div");
      meta.className = "item-meta";
      meta.textContent = (r.notice || "已撤回") + " · " + formatTime(r.time || Date.now());
      card.appendChild(meta);

      var body = document.createElement("div");
      body.className = "item-body";
      body.textContent = r.content || "";
      card.appendChild(body);

      if (r.imgSrc) {
        var img = document.createElement("img");
        img.className = "item-img";
        img.src = r.imgSrc;
        card.appendChild(img);
      }

      listEl.appendChild(card);
    });
  }

  function loadAll() {
    chrome.storage.local.get({ aro_records: [], aro_capture_self: false }, function (res) {
      chkSelf.checked = !!res.aro_capture_self;
      render(Array.isArray(res.aro_records) ? res.aro_records : []);
    });
  }

  chkSelf.addEventListener("change", function () {
    chrome.storage.local.set({ aro_capture_self: chkSelf.checked });
  });

  btnClear.addEventListener("click", function () {
    chrome.storage.local.set({ aro_records: [] }, loadAll);
  });

  loadAll();
})();
