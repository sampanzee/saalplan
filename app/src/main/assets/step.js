// Blaettert einen Tag weiter oder zurueck (ACTION wird ersetzt).
(function () {
  function find(root) {
    var v = root.querySelector('tagesplan-view');
    if (v) return v;
    var e = root.querySelectorAll('*');
    for (var i = 0; i < e.length; i++) if (e[i].shadowRoot) { v = find(e[i].shadowRoot); if (v) return v; }
    return null;
  }
  var v = find(document), b = v && (v.shadowRoot || v).querySelector('button[data-action="ACTION"]');
  if (b) b.click();
  return b ? 'ok' : 'fehlt';
})()
