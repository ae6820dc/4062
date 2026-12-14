(() => {
  if (location.origin !== "https://news.mit.edu" || !document.body) return;
  const key = "09047b93cf35e86b";
  const path = location.pathname.replace(/\/$/, "");
  const old = document.getElementById("mit-news-reader");
  if (old) {
    if (old.dataset.path === path && old.article?.isConnected) return;
    old.dispatchEvent(new Event("dispose"));
  }
  if (!/^\/\d{4}\/[^/]+$/.test(path)) return;
  const article = document.querySelector(".news-article--content, .field--name-body, [itemprop=articleBody]")
    || document.querySelector("main article, article.news-article, main, article, #main-content");
  if (!article || !article.querySelector("p")) return;

  const host = document.createElement("div");
  host.id = "mit-news-reader";
  host.dataset.path = path;
  host.article = article;
  const ui = host.attachShadow({mode: "open"});
  ui.innerHTML = `
    <style>
      :host {all:initial; position:fixed; right:max(16px, env(safe-area-inset-right));
        bottom:calc(16px + env(safe-area-inset-bottom)); z-index:1000;
        font:16px system-ui; color:#14233b}
      button {font:inherit; border:1px solid #cbd3df; border-radius:10px;
        background:#14233b; color:white; padding:8px; cursor:pointer}
      #play {display:block; width:52px; height:52px; padding:0; border-radius:50%;
        font-size:23px; box-shadow:0 4px 16px #0005}
      #play[aria-pressed=true] {background:#8b6500}
      #settings {position:absolute; right:60px; bottom:5px}
      section {position:absolute; right:0; bottom:64px; width:min(260px,75vw);
        background:white; padding:14px; border-radius:12px; box-shadow:0 4px 16px #0005}
      input {display:block; width:100%; margin:16px 0; accent-color:#b8860b}
    </style>
    <button id="play"></button>
    <button id="settings" aria-label="Reading speed" aria-expanded="false">⚙</button>
    <section hidden>
      <label>Reading speed · <output></output>
        <input type="range" min="60" max="1200" step="10">
      </label>
      <button id="reset">Reset to 240 WPM</button>
      <button id="done">Done</button>
    </section>`;
  document.body.append(host);
  const get = selector => ui.querySelector(selector);
  const play = get("#play"), slider = get("input"), panel = get("section");
  function read(name) {
    try { return Number(localStorage.getItem(name)); } catch { return 0; }
  }
  function save(name, value) {
    try { localStorage.setItem(name, value); } catch {}
  }
  function syncSpeed() {
    const speed = read(key);
    slider.value = speed >= 60 && speed <= 1200 ? speed : 240;
    get("output").textContent = slider.value + " WPM";
  }
  syncSpeed();
  slider.oninput = () => {
    save(key, slider.value);
    get("output").textContent = slider.value + " WPM";
  };
  get("#reset").onclick = () => { slider.value = 240; slider.oninput(); };
  get("#settings").onclick = get("#done").onclick = () => {
    panel.hidden = !panel.hidden;
    get("#settings").setAttribute("aria-expanded", String(!panel.hidden));
  };

  const position = key + path;
  const words = [], originals = [];
  let timer, current, index;
  function collect() {
    const segmenter = Intl.Segmenter && new Intl.Segmenter("en", {granularity:"word"});
    const blocks = new Set([document.querySelector("h1"),
      ...article.querySelectorAll("h2,h3,p,li,blockquote")]);
    for (const block of blocks) {
      if (!block || !block.getClientRects().length || block.parentElement.closest("li,blockquote")) continue;
      const walker = document.createTreeWalker(block, NodeFilter.SHOW_TEXT);
      const nodes = [];
      while (walker.nextNode()) nodes.push(walker.currentNode);
      for (const node of nodes) {
        const parent = node.parentElement;
        if (!parent.getClientRects().length || parent.closest("nav,aside,figure,footer,button,script,style,[hidden],[aria-hidden=true]")) continue;
        const text = node.data;
        const parts = segmenter ? segmenter.segment(text) : text.matchAll(/\S+/g);
        const wrapper = document.createElement("span");
        let offset = 0;
        for (const part of parts) {
          if (segmenter && !part.isWordLike) continue;
          const word = document.createElement("span");
          word.textContent = segmenter ? part.segment : part[0];
          wrapper.append(text.slice(offset, part.index), word);
          offset = part.index + word.textContent.length;
          words.push(word);
        }
        if (offset) {
          wrapper.append(text.slice(offset));
          node.replaceWith(wrapper);
          originals.push([wrapper, node]);
        }
      }
    }
  }
  function display(active) {
    play.textContent = active ? "⏸" : "▶";
    play.title = active ? "Pause reading" : read(position) > 0 ? "Resume reading" : "Start reading";
    play.setAttribute("aria-label", play.title);
    play.setAttribute("aria-pressed", String(active));
  }
  function pause() {
    clearTimeout(timer);
    for (const [wrapper, node] of originals) wrapper.replaceWith(node);
    originals.length = words.length = 0;
    current = null;
    display(false);
  }
  function step() {
    if (!host.isConnected || document.hidden || !article.isConnected ||
        location.pathname.replace(/\/$/, "") !== path) return pause();
    if (index >= words.length) {
      save(position, 0);
      return pause();
    }
    const first = !current;
    if (current) current.removeAttribute("style");
    current = words[index];
    save(position, index++);
    current.style.cssText = "background:#ffd54f;color:#111;border-radius:3px;box-shadow:0 0 0 2px #ffd54f";
    const rect = current.getBoundingClientRect();
    if (first || rect.top < 20 || rect.bottom > innerHeight - 35)
      current.scrollIntoView({block:"center",inline:"nearest",behavior:"instant"});
    timer = setTimeout(step, 60000 / Number(slider.value));
  }
  play.onclick = () => {
    if (current) return pause();
    collect();
    const saved = read(position);
    index = Number.isSafeInteger(saved) && saved >= 0 && saved < words.length ? saved : 0;
    display(true);
    step();
  };
  display(false);
  function visibility() { if (document.hidden) pause(); }
  host.addEventListener("pause", pause);
  window.addEventListener("pagehide", pause);
  window.addEventListener("storage", syncSpeed);
  document.addEventListener("visibilitychange", visibility);
  host.addEventListener("dispose", () => {
    pause();
    window.removeEventListener("pagehide", pause);
    window.removeEventListener("storage", syncSpeed);
    document.removeEventListener("visibilitychange", visibility);
    host.remove();
  });
})();
