// Leitet Passkey-Anfragen der Seite an die App weiter. Dort bestaetigt der Nutzer jede einzelne.
(function () {
  if (window !== window.top || !navigator.credentials) return;
  var open = {}, count = 0;
  function enc(b) {
    var u = b instanceof ArrayBuffer ? new Uint8Array(b) : new Uint8Array(b.buffer, b.byteOffset, b.byteLength), s = '';
    for (var i = 0; i < u.length; i++) s += String.fromCharCode(u[i]);
    return btoa(s).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  }
  function dec(s) {
    var t = atob(s.replace(/-/g, '+').replace(/_/g, '/') + '==='.slice((s.length + 3) % 4)), u = new Uint8Array(t.length);
    for (var i = 0; i < t.length; i++) u[i] = t.charCodeAt(i);
    return u.buffer;
  }
  function ask(m) {
    return new Promise(function (ok, no) {
      var port = window.saalplanKey;
      if (!port) return no(new DOMException('App-Passkey fehlt', 'NotAllowedError'));
      port.onmessage = function (e) {
        var a = JSON.parse(e.data), p = open[a.n];
        if (!p) return;
        delete open[a.n];
        if (a.error) { window.__saalplanLogin = true; return p.no(new DOMException(a.error, 'NotAllowedError')); }
        var r = {};
        ['clientDataJSON', 'attestationObject', 'authenticatorData', 'signature', 'userHandle'].forEach(function (k) { if (a[k]) r[k] = dec(a[k]); });
        p.ok({ id: a.id, rawId: dec(a.id), type: 'public-key', authenticatorAttachment: 'platform', response: r, getClientExtensionResults: function () { return {}; } });
      };
      m.n = ++count;
      open[m.n] = { ok: ok, no: no };
      port.postMessage(JSON.stringify(m));
    });
  }
  navigator.credentials.create = function (o) {
    var k = o && o.publicKey;
    if (!k) return Promise.reject(new DOMException('', 'NotSupportedError'));
    if (!(k.pubKeyCredParams || []).some(function (p) { return p.alg === -7; })) return Promise.reject(new DOMException('ES256 fehlt', 'NotAllowedError'));
    return ask({ op: 'create', rpId: (k.rp && k.rp.id) || '', challenge: enc(k.challenge), userId: enc(k.user.id), uv: (k.authenticatorSelection || {}).userVerification || '' });
  };
  navigator.credentials.get = function (o) {
    var k = o && o.publicKey;
    if (!k) return Promise.reject(new DOMException('', 'NotSupportedError'));
    return ask({ op: 'get', rpId: k.rpId || '', challenge: enc(k.challenge), allow: (k.allowCredentials || []).map(function (c) { return enc(c.id); }), uv: k.userVerification || '' });
  };
})();
