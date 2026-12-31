// Liest den Tagesplan aus dem gekapselten Seitenteil <tagesplan-view>. Ergebnis: JSON-Text.
(function () {
  function deep(root, sel, out) {
    Array.prototype.push.apply(out, root.querySelectorAll(sel));
    Array.prototype.forEach.call(root.querySelectorAll('*'), function (e) { if (e.shadowRoot) deep(e.shadowRoot, sel, out); });
    return out;
  }
  function text(el, skip) {
    if (!el) return '';
    var c = el.cloneNode(true);
    if (skip) Array.prototype.forEach.call(c.querySelectorAll(skip), function (x) { x.remove(); });
    return (c.textContent || '').replace(/\s+/g, ' ').trim();
  }
  function visible(el) {
    var r = el.getBoundingClientRect(), s = getComputedStyle(el);
    return r.width > 0 && r.height > 0 && s.visibility !== 'hidden' && s.display !== 'none';
  }
  var out = { date: '', login: false, notes: [], sections: [] };
  out.login = deep(document, 'button,app-button', []).some(function (b) { return /^(Anmelden|Bestätigen)$/i.test(text(b)) && visible(b); });
  // Im Hintergrund vermerkt die App hier, dass die Seite den Passkey verlangt.
  out.login = out.login || !!window.__saalplanLogin;
  var view = deep(document, 'tagesplan-view', [])[0];
  if (view) {
    var root = view.shadowRoot || view, all = function (r, s) { return Array.prototype.slice.call(r.querySelectorAll(s)); };
    var m = text(root.querySelector('h1')).match(/\d{1,2}\.\s*[A-Za-zäÄ]+\s+\d{4}/);
    if (m) out.date = m[0];
    out.notes = all(root, 'app-alert').map(function (a) { return text(a, 'app-icon,svg-icon,i,style'); }).filter(Boolean);
    out.sections = all(root, 'details').map(function (d) {
      return {
        name: text(d.querySelector('summary')),
        cells: all(d, '.cell').map(function (c) {
          return { title: text(c.querySelector('.th')), names: all(c, '.user > span').map(function (u) { return text(u, 'app-icon,svg-icon,i'); }).filter(Boolean) };
        }).filter(function (c) { return c.title; })
      };
    });
  }
  return JSON.stringify(out);
})()
