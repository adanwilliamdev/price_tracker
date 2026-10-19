(function () {
  'use strict';

  var brl = new Intl.NumberFormat('pt-BR', { style: 'currency', currency: 'BRL' });
  var shortDate = new Intl.DateTimeFormat('pt-BR', { day: '2-digit', month: '2-digit' });
  var longDate = new Intl.DateTimeFormat('pt-BR', { day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit' });

  /* ---------- filtros da lista ---------- */
  var filters = document.querySelectorAll('[data-filter]');
  var items = document.querySelectorAll('.item');
  var noMatch = document.getElementById('no-match');
  filters.forEach(function (btn) {
    btn.addEventListener('click', function () {
      var wanted = btn.dataset.filter;
      var shown = 0;
      filters.forEach(function (b) { b.setAttribute('aria-pressed', String(b === btn)); });
      items.forEach(function (item) {
        var ok = wanted === 'all' || item.dataset.tags.split(' ').indexOf(wanted) !== -1;
        item.hidden = !ok;
        if (ok) shown++;
      });
      if (noMatch) noMatch.hidden = shown !== 0;
    });
  });

  /* ---------- confirmação ao remover / envio sem duplo clique ---------- */
  document.addEventListener('submit', function (e) {
    var form = e.target;
    var msg = form.dataset.confirm;
    if (msg && !window.confirm(msg)) { e.preventDefault(); return; }
    var btn = form.querySelector('button[type=submit][data-busy]');
    if (btn) { btn.disabled = true; btn.textContent = btn.dataset.busy; }
  });

  /* ---------- imagem quebrada vira a inicial do produto ---------- */
  document.querySelectorAll('.item-thumb img').forEach(function (img) {
    img.addEventListener('error', function () {
      var span = document.createElement('span');
      span.setAttribute('aria-hidden', 'true');
      span.textContent = img.dataset.initial || '?';
      img.replaceWith(span);
    });
  });

  /* ---------- histórico de preços ---------- */
  var cache = {};
  document.querySelectorAll('[data-history-url]').forEach(function (btn) {
    var host = document.getElementById(btn.getAttribute('aria-controls'));
    btn.addEventListener('click', function () {
      var open = btn.getAttribute('aria-expanded') === 'true';
      btn.setAttribute('aria-expanded', String(!open));
      host.hidden = open;
      if (open) return;
      host.textContent = 'Carregando histórico…';
      var url = btn.dataset.historyUrl;
      var load = cache[url] ? Promise.resolve(cache[url]) :
        fetch(url, { headers: { Accept: 'application/json' } }).then(function (r) {
          if (!r.ok) throw new Error(r.status);
          return r.json();
        });
      load.then(function (data) {
        cache[url] = data;
        draw(host, data);
        host._redraw = function () { draw(host, data); };
      }).catch(function () {
        host.textContent = 'Não foi possível carregar o histórico. Atualize a página e tente de novo.';
      });
    });
  });

  var resizeTimer;
  window.addEventListener('resize', function () {
    clearTimeout(resizeTimer);
    resizeTimer = setTimeout(function () {
      document.querySelectorAll('.item-chart').forEach(function (h) {
        if (!h.hidden && h._redraw) h._redraw();
      });
    }, 150);
  });

  function draw(host, data) {
    var rows = data.history.map(function (r) { return { t: new Date(r.date).getTime(), price: r.price }; });
    host.textContent = '';

    if (rows.length === 0) {
      host.textContent = 'Ainda não há leituras. Use “Verificar agora” para registrar o primeiro preço.';
      return;
    }
    if (rows.length === 1) {
      host.textContent = 'Só há uma leitura: ' + brl.format(rows[0].price) + ' em ' +
        longDate.format(rows[0].t) + '. O gráfico aparece a partir da segunda.';
      return;
    }

    var W = Math.max(host.clientWidth, 280), H = 230;
    var m = { t: 14, r: 14, b: 26, l: W < 480 ? 80 : 86 };
    var prices = rows.map(function (r) { return r.price; });
    var lo = Math.min.apply(null, prices.concat(data.target));
    var hi = Math.max.apply(null, prices.concat(data.target));
    var pad = (hi - lo) * 0.12 || hi * 0.05;
    lo = Math.max(0, lo - pad); hi += pad;

    var t0 = rows[0].t, t1 = rows[rows.length - 1].t;
    var x = function (t) { return m.l + (t - t0) / ((t1 - t0) || 1) * (W - m.l - m.r); };
    var y = function (p) { return m.t + (1 - (p - lo) / (hi - lo)) * (H - m.t - m.b); };

    var svg = '<svg viewBox="0 0 ' + W + ' ' + H + '" role="img" aria-label="Histórico de preços: de ' +
      brl.format(rows[0].price) + ' para ' + brl.format(rows[rows.length - 1].price) +
      ', mínimo ' + brl.format(Math.min.apply(null, prices)) + ', máximo ' + brl.format(Math.max.apply(null, prices)) + '">';

    for (var i = 0; i < 4; i++) {
      var v = lo + (hi - lo) * i / 3, yy = y(v).toFixed(1);
      svg += '<line class="chart-grid" x1="' + m.l + '" x2="' + (W - m.r) + '" y1="' + yy + '" y2="' + yy + '"/>' +
             '<text class="chart-axis" x="' + (m.l - 8) + '" y="' + (+yy + 4) + '" text-anchor="end">' + brl.format(v) + '</text>';
    }
    svg += '<text class="chart-axis" x="' + m.l + '" y="' + (H - 6) + '">' + shortDate.format(t0) + '</text>' +
           '<text class="chart-axis" x="' + (W - m.r) + '" y="' + (H - 6) + '" text-anchor="end">' + shortDate.format(t1) + '</text>';

    var pts = rows.map(function (r) { return x(r.t).toFixed(1) + ',' + y(r.price).toFixed(1); });
    var base = y(lo).toFixed(1);
    svg += '<polygon class="chart-area" points="' + x(t0).toFixed(1) + ',' + base + ' ' + pts.join(' ') + ' ' + x(t1).toFixed(1) + ',' + base + '"/>' +
           '<polyline class="chart-line" points="' + pts.join(' ') + '"/>';

    var ty = y(data.target).toFixed(1);
    svg += '<line class="chart-target" x1="' + m.l + '" x2="' + (W - m.r) + '" y1="' + ty + '" y2="' + ty + '"/>' +
           '<text class="chart-target-label" x="' + (m.l + 6) + '" y="' + (+ty - 6) + '">Desejado ' + brl.format(data.target) + '</text>' +
           '<circle class="chart-dot" r="5" cx="' + x(t1).toFixed(1) + '" cy="' + y(rows[rows.length - 1].price).toFixed(1) + '" id="dot-' + host.id + '"/>';
    svg += '</svg><div class="chart-tip" hidden></div>';
    host.innerHTML = svg;

    var el = host.querySelector('svg'), tip = host.querySelector('.chart-tip'), dot = host.querySelector('.chart-dot');
    function nearest(clientX) {
      var rect = el.getBoundingClientRect();
      var px = (clientX - rect.left) * (W / rect.width);
      var best = rows[0], d = Infinity;
      rows.forEach(function (r) { var dd = Math.abs(x(r.t) - px); if (dd < d) { d = dd; best = r; } });
      return { row: best, scale: rect.width / W };
    }
    function show(e) {
      var n = nearest(e.clientX), r = n.row;
      dot.setAttribute('cx', x(r.t).toFixed(1)); dot.setAttribute('cy', y(r.price).toFixed(1));
      tip.textContent = brl.format(r.price) + ' em ' + longDate.format(r.t);
      tip.hidden = false;
      var svgBox = el.getBoundingClientRect(), hostBox = host.getBoundingClientRect();
      tip.style.left = Math.min(Math.max(x(r.t) * n.scale, 70), svgBox.width - 70) + 'px';
      tip.style.top = (svgBox.top - hostBox.top + y(r.price) * n.scale - 12) + 'px';
    }
    el.addEventListener('pointermove', show);
    el.addEventListener('pointerdown', show);
    el.addEventListener('pointerleave', function () { tip.hidden = true; });
  }
})();
