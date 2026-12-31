// Liest den sichtbaren Tagesplan. Ergebnis: JSON-Text.
(function () {
  function lines(el) {
    return (el.innerText || '').split('\n').map(function (s) { return s.replace(/\s+/g, ' ').trim(); }).filter(Boolean);
  }
  function visible(el) {
    var r = el.getBoundingClientRect(), s = getComputedStyle(el);
    return r.width > 0 && r.height > 0 && s.visibility !== 'hidden' && s.display !== 'none';
  }
  var out = { date: '', login: false, notes: [], sections: [] };
  Array.prototype.forEach.call(document.querySelectorAll('h1,h2,h3,h4,h5,h6'), function (h) {
    var m = (h.textContent || '').match(/\d{1,2}\.\s*[A-Za-zäÄ]+\s+\d{4}/);
    if (m && !out.date) out.date = m[0];
  });
  out.login = Array.prototype.some.call(document.querySelectorAll('button'), function (b) {
    return /^\s*Anmelden\s*$/.test(b.innerText || '') && visible(b);
  });
  var ds = Array.prototype.slice.call(document.querySelectorAll('details'));
  ds.forEach(function (d) {
    d.open = true;
    var sum = d.querySelector('summary'), cells = [];
    Array.prototype.forEach.call(d.children, function (box) {
      if (box === sum) return;
      Array.prototype.forEach.call(box.children, function (c) {
        var l = lines(c);
        if (!l.length) return;
        var title = l.shift();
        if (l.length && /^\d[\d\/ ]*$/.test(l[0])) title += ' ' + l.shift();
        cells.push({ title: title, names: l });
      });
    });
    out.sections.push({ name: sum ? (sum.textContent || '').replace(/\s+/g, ' ').trim() : '', cells: cells });
  });
  if (ds.length) {
    var el = ds[0].previousElementSibling;
    while (el) {
      if (!el.querySelector('h1,h2,h3,h4,h5,h6') && !/^(NAV|HEADER|DETAILS)$/.test(el.tagName)) {
        var icons = Array.prototype.map.call(el.querySelectorAll('i'), function (i) { return (i.textContent || '').trim(); });
        var ls = lines(el).map(function (s) {
          return s.replace(/^(warning|lightbulb|info|error|campaign|event|school|notifications)(\s+|$)/, '');
        }).filter(function (s) { return s && icons.indexOf(s) < 0; });
        out.notes = ls.concat(out.notes);
      }
      el = el.previousElementSibling;
    }
  }
  return JSON.stringify(out);
})()
