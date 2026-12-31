// Eingebettete Browser liefern diese Angaben teils nicht; ohne sie bricht manche Seite ab.
(function () {
  try {
    var u = navigator.userAgentData;
    if (u && u.brands && u.brands.length) return;
    var v = (navigator.userAgent.match(/Chrome\/(\d+)/) || [])[1] || '0';
    var a = (navigator.userAgent.match(/Android ([\d.]+)/) || [])[1] || '';
    var base = { brands: [{ brand: 'Chromium', version: v }, { brand: 'Android WebView', version: v }], mobile: true, platform: 'Android' };
    var full = Object.assign({}, base, {
      getHighEntropyValues: function () {
        return Promise.resolve(Object.assign({}, base, { architecture: '', bitness: '', model: '', platformVersion: a, uaFullVersion: v, fullVersionList: base.brands }));
      },
      toJSON: function () { return base; }
    });
    Object.defineProperty(navigator, 'userAgentData', { value: full, configurable: true });
    window.__saalplanCompat = true;
  } catch (e) { }
})();
