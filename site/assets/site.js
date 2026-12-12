(function(){
  var docEl = document.documentElement;
  function qAll(sel, root) { return Array.prototype.slice.call((root || document).querySelectorAll(sel)); }
  function qOne(sel, root) { return (root || document).querySelector(sel); }

  var statusEl = qOne('#status');
  function announce(text) {
    if (!statusEl) return;
    statusEl.textContent = '';
    setTimeout(function(){ statusEl.textContent = text; }, 30);
  }

  /* Theme toggle: icon-only (.gi-theme) with localized aria-label & title (PAGE-STYLE 3.14) */
  var themeBtn = qOne('#themeBtn');
  var themeMeta = qOne('meta[name="theme-color"]');
  function syncThemeControls() {
    var cur = docEl.getAttribute('data-theme') === 'light' ? 'light' : 'dark';
    if (themeMeta) themeMeta.setAttribute('content', cur === 'light' ? '#eef3ea' : '#0a0f0a');
    if (!themeBtn) return;
    var lbl = cur === 'light'
      ? (themeBtn.getAttribute('data-label-dark') || 'Switch to dark theme')
      : (themeBtn.getAttribute('data-label-light') || 'Switch to light theme');
    themeBtn.setAttribute('aria-label', lbl);
    themeBtn.setAttribute('title', lbl);
  }
  syncThemeControls();
  if (themeBtn) {
    themeBtn.addEventListener('click', function(){
      var next = docEl.getAttribute('data-theme') === 'light' ? 'dark' : 'light';
      docEl.setAttribute('data-theme', next);
      try { localStorage.setItem('sza-theme', next); } catch (e) {}
      syncThemeControls();
    });
  }

  /* Language switcher (RU / EN / UA) and footer language links: writes sza-lang ('ru'|'en'|'ua') */
  qAll('.seg button[data-lang][data-href]').forEach(function(btn){
    btn.addEventListener('click', function(){
      var lang = btn.getAttribute('data-lang');
      var href = btn.getAttribute('data-href');
      if (lang === 'ru' || lang === 'en' || lang === 'ua') {
        try { localStorage.setItem('sza-lang', lang); } catch (e) {}
      }
      if (href) location.href = href;
    });
  });
  qAll('a[data-lang]').forEach(function(link){
    link.addEventListener('click', function(){
      var lang = link.getAttribute('data-lang');
      if (lang === 'ru' || lang === 'en' || lang === 'ua') {
        try { localStorage.setItem('sza-lang', lang); } catch (e) {}
      }
    });
  });

  /* Copy-to-clipboard boxes: localized Copy -> Copied without moving sibling controls */
  qAll('.copybox .copy').forEach(function(btn){
    btn.addEventListener('click', function(){
      var text = btn.getAttribute('data-copy') || '';
      var doneWord = (qOne('.cl-done', btn) && qOne('.cl-done', btn).textContent) || 'Copied';
      function markDone() {
        btn.classList.add('done');
        announce(doneWord);
        setTimeout(function(){ btn.classList.remove('done'); }, 1600);
      }
      if (navigator.clipboard && navigator.clipboard.writeText) {
        navigator.clipboard.writeText(text).then(markDone, function(){
          fallbackCopy(text);
          markDone();
        });
      } else {
        fallbackCopy(text);
        markDone();
      }
    });
  });
  function fallbackCopy(text) {
    try {
      var ta = document.createElement('textarea');
      ta.value = text;
      ta.setAttribute('readonly', '');
      ta.style.position = 'fixed';
      ta.style.opacity = '0';
      document.body.appendChild(ta);
      ta.select();
      document.execCommand('copy');
      ta.remove();
    } catch (e) {}
  }

  /* Deep-linked <details class="sec"> auto-open */
  function openFromHash() {
    if (!location.hash || location.hash.length < 2) return;
    var id = location.hash.slice(1);
    var target = document.getElementById(id);
    if (!target) return;
    var details = target.tagName === 'DETAILS' ? target : target.closest('details.sec');
    if (details) details.open = true;
    target.scrollIntoView();
  }
  openFromHash();
  window.addEventListener('hashchange', openFromHash);

  /* Expand all / collapse all controls for pages with 4+ <details class="sec"> */
  var expandAllBtn = qOne('#expandAllBtn');
  var collapseAllBtn = qOne('#collapseAllBtn');
  if (expandAllBtn) {
    expandAllBtn.addEventListener('click', function(){
      qAll('details.sec').forEach(function(d){ d.open = true; });
    });
  }
  if (collapseAllBtn) {
    collapseAllBtn.addEventListener('click', function(){
      qAll('details.sec').forEach(function(d){ d.open = false; });
    });
  }

  /* Back-to-top button */
  var toTop = qOne('#toTop');
  if (toTop) {
    function syncTop() {
      if (window.scrollY > 520) toTop.classList.add('show');
      else toTop.classList.remove('show');
    }
    window.addEventListener('scroll', syncTop, { passive: true });
    syncTop();
    toTop.addEventListener('click', function(){
      var reduce = window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
      window.scrollTo({ top: 0, behavior: reduce ? 'auto' : 'smooth' });
    });
  }
})();
