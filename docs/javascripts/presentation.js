(function () {
  var STORAGE_KEY = "ydata-ai-coding-presentation-mode";

  function applyMode(enabled) {
    document.body.classList.toggle("presentation-mode", enabled);
    var btn = document.getElementById("presentation-toggle-btn");
    if (btn) {
      btn.textContent = enabled ? "退出投屏 (P)" : "投屏模式 (P)";
      btn.setAttribute("aria-pressed", String(enabled));
    }
  }

  function isEnabled() {
    return document.body.classList.contains("presentation-mode");
  }

  function toggleMode() {
    var next = !isEnabled();
    try {
      localStorage.setItem(STORAGE_KEY, next ? "1" : "0");
    } catch (e) {}
    applyMode(next);
  }

  function mountButton() {
    if (document.getElementById("presentation-toggle-btn")) {
      return;
    }
    var btn = document.createElement("button");
    btn.id = "presentation-toggle-btn";
    btn.type = "button";
    btn.className = "presentation-toggle-btn";
    btn.title = "切换课堂投屏模式（隐藏侧边栏并放大字号），快捷键 P";
    btn.addEventListener("click", toggleMode);
    document.body.appendChild(btn);

    var saved = false;
    try {
      saved = localStorage.getItem(STORAGE_KEY) === "1";
    } catch (e) {}
    applyMode(saved);
  }

  document.addEventListener("keydown", function (e) {
    if (e.altKey || e.ctrlKey || e.metaKey) return;
    var tag = (e.target && e.target.tagName || "").toLowerCase();
    if (tag === "input" || tag === "textarea" || tag === "select" || (e.target && e.target.isContentEditable)) {
      return;
    }
    if (e.key === "p" || e.key === "P") {
      e.preventDefault();
      toggleMode();
    }
  });

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", mountButton);
  } else {
    mountButton();
  }
})();
