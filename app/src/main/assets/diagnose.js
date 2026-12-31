// Nur der Aufbau der Seite: Buchstaben ausserhalb der Ueberschriften werden durch x ersetzt.
(function () {
  function walk(n, keep) {
    if (n.nodeType === 3) {
      var t = n.nodeValue.replace(/\s+/g, ' ');
      return keep ? t : t.replace(/[^\s\d.,:!()\/]/g, 'x');
    }
    if (n.nodeType !== 1 || /^(SCRIPT|STYLE|SVG|PATH|LINK|META|INPUT|TEXTAREA)$/i.test(n.tagName)) return n.nodeType === 1 ? '<' + n.tagName.toLowerCase() + '/>' : '';
    var k = /^(SUMMARY|I|APP-ICON|H1)$/.test(n.tagName) || n.className === 'th';
    var c = typeof n.className === 'string' && n.className ? ' class="' + n.className + '"' : '';
    var s = '<' + n.tagName.toLowerCase() + c + '>';
    if (n.shadowRoot) { s += '#shadow:'; for (var y = n.shadowRoot.firstChild; y; y = y.nextSibling) s += walk(y, k); s += '#ende'; }
    for (var x = n.firstChild; x; x = x.nextSibling) s += walk(x, k);
    return s + '</' + n.tagName.toLowerCase() + '>';
  }
  return walk(document.body, false).slice(0, 60000);
})()
