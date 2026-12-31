// Sucht im oeffentlichen Programmcode der Seite die Stellen zur Passkey-Anmeldung. Keine Eingaben, keine Plandaten.
(function () {
  window.__saalplanReport = '';
  var out = [];
  ['userAgentData', 'serviceWorker', 'credentials', 'locks', 'permissions', 'storage', 'share'].forEach(function (k) { out.push('navigator.' + k + '=' + (k in navigator)); });
  ['Notification', 'PushManager', 'PublicKeyCredential', 'indexedDB', 'BroadcastChannel'].forEach(function (k) { out.push(k + '=' + (k in window)); });
  var urls = {};
  Array.prototype.forEach.call(document.querySelectorAll('script[src],link[rel=modulepreload]'), function (s) { urls[s.src || s.href] = 1; });
  performance.getEntriesByType('resource').forEach(function (r) { if (/\.m?js(\?|$)/.test(r.name)) urls[r.name] = 1; });
  var list = Object.keys(urls).filter(function (u) { return u.indexOf(location.origin + '/') === 0; });
  function find(name, t) {
    var re = /navigator\.credentials|PublicKeyCredential|not registered on this device/g, m, end = -1, n = 0;
    out.push('== ' + name + ' (' + t.length + ')');
    while ((m = re.exec(t)) && n < 150) {
      var from = Math.max(end, m.index - 300); end = m.index + 400; n++;
      out.push(m.index + ': ' + t.slice(from, end).replace(/\s+/g, ' '));
    }
  }
  Array.prototype.forEach.call(document.querySelectorAll('script:not([src])'), function (s, i) { find('inline' + i, s.textContent || ''); });
  Promise.all(list.map(function (u) {
    return fetch(u).then(function (r) { return r.text(); }).then(function (t) { find(u.split('?')[0].replace(location.origin, ''), t); }, function () { out.push('nicht lesbar: ' + u.split('?')[0]); });
  })).then(function () { window.__saalplanReport = out.join('\n').slice(0, 90000); });
  return 'ok';
})()
