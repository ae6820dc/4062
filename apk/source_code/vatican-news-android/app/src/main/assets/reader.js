(speed => {
  if (location.protocol !== "https:" ||
      !(location.hostname === "vaticannews.va" || location.hostname.endsWith(".vaticannews.va")) || !document.body) return;
  const key = "6a40e8b41101c0e8";
  function articlePath() {
    const params = new URLSearchParams(location.search);
    const id = params.get("id") || params.get("articleId") || params.get("docid");
    return location.pathname.replace(/\/$/, "") + (id ? "?id=" + encodeURIComponent(id) : "");
  }
  const path = articlePath();
  const old = document.getElementById("news-word-reader");
  if (old) {
    if (old.dataset.path === path && old.article?.isConnected) {
      old.dataset.wpm = speed;
      return;
    }
    old.dispatchEvent(new Event("dispose"));
  }
  if (!path || path === "/en.html" || /^\/(index|home)(\.html?)?$/i.test(path)) return;
  const selectors = [
    "[itemprop=articleBody]", ".section__content, .article__body, .article-content, .text.parbase",
    ".article__text, .article-text, .entry-content, .article-detail, .story-body",
    "main article, article", "main, [role=main], #main-content, #main, .content", "body"
  ];
  let article;
  for (const selector of selectors) {
    const candidates = [...document.querySelectorAll(selector)].filter(element =>
      element.getClientRects().length && element.querySelector("p") &&
      !element.closest("aside, nav, footer, [hidden]"));
    if (candidates.length > 1 && selector === "main article, article") break;
    article = candidates.sort((a, b) => b.textContent.length - a.textContent.length)[0];
    if (article) break;
  }
  if (!article || (article === document.body && !document.querySelector("h1"))) return;

  const host = document.createElement("div");
  host.id = "news-word-reader";
  host.dataset.path = path;
  host.article = article;
  host.dataset.wpm = speed;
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
    </style>
    <button id="play"></button>`;
  document.body.append(host);
  const play = ui.querySelector("#play");
  function read(name) {
    try { return Number(localStorage.getItem(name)); } catch { return 0; }
  }
  function save(name, value) {
    try { localStorage.setItem(name, value); } catch {}
  }
  const position = key + ":" + location.hostname + path;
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
        if (!parent.getClientRects().length || parent.closest("nav,aside,figure,footer,button,form,.related,.comments,.advertisement,[role=navigation],script,style,[hidden],[aria-hidden=true]")) continue;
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
        articlePath() !== path) return pause();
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
    timer = setTimeout(step, 60000 / Number(host.dataset.wpm));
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
  document.addEventListener("visibilitychange", visibility);
  host.addEventListener("dispose", () => {
    pause();
    window.removeEventListener("pagehide", pause);
    document.removeEventListener("visibilitychange", visibility);
    host.remove();
  });
})
