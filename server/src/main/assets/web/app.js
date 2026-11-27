(function () {
  'use strict';

  // ---------------------------------------------------------------- helpers
  var $ = function (sel, root) { return (root || document).querySelector(sel); };
  var STATUS_TEXT = { IDLE: 'Stopped', BUFFERING: 'Buffering', PLAYING: 'Playing', PAUSED: 'Paused', ENDED: 'Ended', ERROR: 'Error' };
  var RESIZE_TEXT = { FIT: 'Fit', FILL: 'Stretch', ZOOM: 'Zoom' };
  var DEFAULT_SPEEDS = [0.5, 0.75, 1, 1.25, 1.5, 1.75, 2];

  function store(key, value) {
    try { if (value === undefined) return localStorage.getItem(key); if (value === null) localStorage.removeItem(key); else localStorage.setItem(key, value); } catch (e) { /* private mode */ }
    return null;
  }
  function esc(s) { return String(s == null ? '' : s).replace(/[&<>"']/g, function (c) { return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]; }); }
  function fmtTime(ms) {
    if (!isFinite(ms) || ms < 0) ms = 0;
    var s = Math.floor(ms / 1000), h = Math.floor(s / 3600), m = Math.floor((s % 3600) / 60), sec = s % 60;
    return (h ? h + ':' + String(m).padStart(2, '0') : m) + ':' + String(sec).padStart(2, '0');
  }
  function fmtSize(b) {
    if (b < 1024) return b + ' B';
    var u = ['KB', 'MB', 'GB', 'TB'], i = -1;
    do { b /= 1024; i++; } while (b >= 1024 && i < u.length - 1);
    return (b >= 100 ? b.toFixed(0) : b.toFixed(1)) + ' ' + u[i];
  }
  function fmtDate(ts) {
    var d = new Date(ts), now = new Date();
    var sameDay = d.toDateString() === now.toDateString();
    return sameDay ? d.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }) : d.toLocaleDateString([], { month: 'short', day: 'numeric' });
  }
  function ext(name) { var i = name.lastIndexOf('.'); return i < 0 ? '' : name.slice(i + 1).toLowerCase(); }
  function haptic() { try { if (navigator.vibrate) navigator.vibrate(8); } catch (e) { /* ignore */ } }
  function throttle(fn, ms) {
    var last = 0, timer = null, lastArgs;
    return function () {
      lastArgs = arguments;
      var now = Date.now(), wait = ms - (now - last);
      if (wait <= 0) { last = now; fn.apply(null, lastArgs); }
      else if (!timer) timer = setTimeout(function () { timer = null; last = Date.now(); fn.apply(null, lastArgs); }, wait);
    };
  }

  // ---------------------------------------------------------------- state
  var app = {
    token: store('reelay_token'),
    info: null,
    player: null,
    receivedAt: 0,
    library: [],
    recent: [],
    ws: null,
    wsRetry: 0,
    reconnectTimer: null,
    seeking: false,
    volumeDragging: false,
    lastTracksKey: '',
    uploads: [],
    uploading: false,
  };

  // ---------------------------------------------------------------- toasts
  function toast(message, isError) {
    var el = document.createElement('div');
    el.className = 'toast' + (isError ? ' error' : '');
    el.textContent = message;
    $('#toasts').appendChild(el);
    setTimeout(function () { el.classList.add('out'); setTimeout(function () { el.remove(); }, 300); }, isError ? 5000 : 3000);
  }

  // ---------------------------------------------------------------- api
  function api(path, opts) {
    opts = opts || {};
    var headers = {};
    if (app.token) headers.Authorization = 'Bearer ' + app.token;
    var body;
    if (opts.body !== undefined) { headers['Content-Type'] = 'application/json'; body = JSON.stringify(opts.body); }
    return fetch(path, { method: opts.method || 'GET', headers: headers, body: body, cache: 'no-store' })
      .catch(function () { throw new Error('Can’t reach the TV. Make sure it’s on and on the same Wi-Fi.'); })
      .then(function (res) {
        return res.json().catch(function () { return null; }).then(function (data) {
          if (res.status === 401 && path !== '/api/pair') {
            showPair();
            throw new Error((data && data.error) || 'Pairing required.');
          }
          if (!res.ok) throw new Error((data && data.error) || ('Request failed (' + res.status + ')'));
          if (data && data.state) applyState(data.state);
          return data;
        });
      });
  }
  function post(path, body) { return api(path, { method: 'POST', body: body }); }
  function cmd(path, body) { return post(path, body).catch(function (e) { toast(e.message, true); }); }

  // ---------------------------------------------------------------- connection
  function setConn(stateName, text) {
    var el = $('#conn');
    el.dataset.state = stateName;
    $('#connText').textContent = text || ({ online: 'Connected', offline: 'Offline', connecting: 'Connecting' })[stateName];
  }

  function connect() {
    if (app.ws && app.ws.readyState <= 1) return;
    var proto = location.protocol === 'https:' ? 'wss://' : 'ws://';
    var url = proto + location.host + '/ws' + (app.token ? '?token=' + encodeURIComponent(app.token) : '');
    var ws;
    try { ws = new WebSocket(url); } catch (e) { scheduleReconnect(); return; }
    app.ws = ws;
    setConn('connecting');
    ws.onopen = function () { app.wsRetry = 0; setConn('online'); };
    ws.onmessage = function (ev) {
      var msg;
      try { msg = JSON.parse(ev.data); } catch (e) { return; }
      handleMessage(msg);
    };
    ws.onclose = function () {
      if (app.ws === ws) app.ws = null;
      setConn('offline', 'Reconnecting');
      scheduleReconnect();
    };
    ws.onerror = function () { try { ws.close(); } catch (e) { /* ignore */ } };
  }

  function scheduleReconnect() {
    clearTimeout(app.reconnectTimer);
    var delay = Math.min(1000 * Math.pow(2, app.wsRetry++), 8000);
    app.reconnectTimer = setTimeout(function () {
      api('/api/info').then(function (info) {
        app.info = info;
        if (info.pinRequired && !info.authorized) { setConn('offline', 'Not paired'); showPair(); return; }
        connect();
      }).catch(function () { setConn('offline'); scheduleReconnect(); });
    }, delay);
  }

  setInterval(function () { if (app.ws && app.ws.readyState === 1) { try { app.ws.send('ping'); } catch (e) { /* ignore */ } } }, 25000);
  document.addEventListener('visibilitychange', function () {
    if (!document.hidden && !app.ws) { app.wsRetry = 0; scheduleReconnect(); }
  });

  function handleMessage(msg) {
    switch (msg.type) {
      case 'state': applyState(msg.data); break;
      case 'library': app.library = msg.data || []; renderLibrary(); break;
      case 'recent': app.recent = msg.data || []; renderRecent(); break;
      case 'toast': if (msg.data && msg.data.message) toast(msg.data.message, msg.data.error); break;
      default: break;
    }
  }

  // ---------------------------------------------------------------- pairing
  function showPair(error) {
    $('#pairModal').hidden = false;
    var errEl = $('#pairError');
    errEl.hidden = !error;
    errEl.textContent = error || '';
    setTimeout(function () { $('#pinInput').focus(); }, 50);
  }
  function hidePair() { $('#pairModal').hidden = true; }
  function pair(pin) {
    return post('/api/pair', { pin: pin }).then(function (res) {
      app.token = res.token;
      store('reelay_token', res.token);
      hidePair();
      toast('Paired with your TV');
      return loadInfo().then(connect);
    }).catch(function (e) { showPair(e.message); });
  }

  // ---------------------------------------------------------------- rendering
  function applyState(s) {
    if (!s) return;
    app.player = s;
    app.receivedAt = Date.now();
    render();
  }

  function currentPosition() {
    var s = app.player;
    if (!s) return 0;
    var pos = s.positionMs;
    if (s.status === 'PLAYING') pos += (Date.now() - app.receivedAt) * (s.speed || 1);
    if (s.durationMs > 0) pos = Math.min(pos, s.durationMs);
    return pos;
  }

  function setRangeFill(input) {
    var min = +input.min, max = +input.max, val = +input.value;
    input.style.setProperty('--fill', (max > min ? ((val - min) / (max - min)) * 100 : 0) + '%');
  }

  function render() {
    var s = app.player;
    if (!s) return;
    var media = s.media;
    var hasMedia = !!media;
    var card = $('#nowCard');
    card.dataset.status = s.status;

    $('#statusChip').textContent = STATUS_TEXT[s.status] || s.status;
    $('#liveChip').hidden = !s.isLive;
    var formatChip = $('#formatChip');
    formatChip.hidden = !s.videoFormat;
    formatChip.textContent = s.videoFormat || '';
    $('#nowTitle').textContent = hasMedia ? media.title : 'Nothing playing';
    var source = 'Paste a link or upload a file to start.';
    if (hasMedia) source = media.kind === 'LIBRARY' ? media.libraryId : media.kind === 'DEVICE' ? 'File on the TV' : media.uri;
    $('#nowSource').textContent = source;
    $('#nowSource').title = source;
    $('#nowArt use').setAttribute('href', hasMedia && media.libraryId && /\.(mp3|m4a|aac|flac|ogg|oga|opus|wav|mka)$/i.test(media.libraryId) ? '#i-music' : '#i-movie');
    document.title = hasMedia ? (s.status === 'PLAYING' ? '▶ ' : '') + media.title + ' · Reelay' : 'Reelay';

    // banners
    $('#errorBanner').hidden = !s.error;
    $('#errorText').textContent = s.error || '';
    $('#warningBanner').hidden = !s.warning || !!s.error;
    $('#warningBanner').textContent = s.warning || '';

    // controls availability
    document.querySelectorAll('[data-needs-media]').forEach(function (b) { b.disabled = !hasMedia; });
    $('#prevBtn').disabled = !hasMedia;
    $('#nextBtn').disabled = !s.hasNext;

    var playing = s.status === 'PLAYING' || s.status === 'BUFFERING';
    var icon = playing ? '#i-pause' : '#i-play';
    document.querySelectorAll('#playIcon, .pad-play-icon, .dock-play-icon').forEach(function (u) { u.setAttribute('href', icon); });

    // progress
    var seekable = hasMedia && s.isSeekable && s.durationMs > 0;
    $('#progressRow').hidden = hasMedia && s.isLive && !seekable;
    var seek = $('#seekRange');
    seek.disabled = !seekable;
    renderPosition();
    var buffered = s.durationMs > 0 ? Math.min(100, (s.bufferedPositionMs / s.durationMs) * 100) : 0;
    $('#bufferBar').style.width = buffered + '%';
    $('#durText').textContent = s.durationMs > 0 ? fmtTime(s.durationMs) : (s.isLive ? 'LIVE' : '--:--');

    // volume
    if (!app.volumeDragging) {
      var vol = $('#volumeRange');
      vol.value = s.volume;
      setRangeFill(vol);
      $('#volText').textContent = s.volume;
    }
    $('#muteIcon').setAttribute('href', s.muted || s.volume === 0 ? '#i-mute' : '#i-vol');
    $('#muteBtn').classList.toggle('danger', !!s.muted);

    // speed
    document.querySelectorAll('#speedGroup button').forEach(function (b) {
      b.classList.toggle('active', Math.abs(+b.dataset.speed - s.speed) < 0.01);
      b.disabled = !hasMedia;
    });
    $('#resizeText').textContent = RESIZE_TEXT[s.resizeMode] || 'Fit';

    // subtitles adjustments
    $('#syncValue').textContent = (s.subtitleOffsetMs > 0 ? '+' : '') + (s.subtitleOffsetMs / 1000).toFixed(1) + ' s';
    var hint = $('#syncHint');
    hint.classList.toggle('warn', !!s.subtitleSyncLimited);
    hint.textContent = s.subtitleSyncLimited
      ? 'Embedded subtitles can only be delayed. To show them earlier, load an external subtitle file.'
      : 'Positive values delay subtitles; negative values show them earlier.';
    $('#sizeValue').textContent = Math.round(s.subtitleScale * 100) + '%';

    renderTracks(s);
    updateDock(hasMedia);
    markCurrentLibraryItem();
  }

  function renderPosition() {
    var s = app.player;
    if (!s || app.seeking) return;
    var pos = currentPosition();
    $('#posText').textContent = fmtTime(pos);
    var seek = $('#seekRange');
    seek.value = s.durationMs > 0 ? Math.round((pos / s.durationMs) * 1000) : 0;
    setRangeFill(seek);
  }
  setInterval(function () { if (app.player && app.player.status === 'PLAYING') renderPosition(); }, 250);

  function trackButton(t, kind) {
    var tags = '';
    if (t.external) tags += '<span class="tag">File</span>';
    if (!t.supported) tags += '<span class="tag bad">Unsupported</span>';
    var detail = [t.details].filter(Boolean).join(' · ');
    return '<button class="track' + (t.selected ? ' selected' : '') + '" data-act="' + kind + '" data-id="' + esc(t.id) + '">' +
      '<span class="radio"></span><span class="track-text"><span class="track-label">' + esc(t.label) + '</span>' +
      (detail ? '<span class="track-detail">' + esc(detail) + '</span>' : '') + '</span>' + tags + '</button>';
  }

  function renderTracks(s) {
    var key = JSON.stringify([s.media && s.media.id, s.audioTracks, s.subtitleTracks, s.selectedAudioId, s.selectedSubtitleId]);
    if (key === app.lastTracksKey) return;
    app.lastTracksKey = key;
    var audio = $('#audioList'), subs = $('#subtitleList');
    if (!s.media) {
      audio.innerHTML = '<p class="empty">Start playback to see audio tracks.</p>';
      subs.innerHTML = '<p class="empty">Start playback to see subtitles.</p>';
      return;
    }
    audio.innerHTML = s.audioTracks.length
      ? s.audioTracks.map(function (t) { return trackButton(t, 'audio'); }).join('')
      : '<p class="empty">No selectable audio tracks.</p>';
    var off = '<button class="track' + (!s.subtitlesEnabled ? ' selected' : '') + '" data-act="subOff">' +
      '<span class="radio"></span><span class="track-text"><span class="track-label">Off</span></span></button>';
    subs.innerHTML = off + s.subtitleTracks.map(function (t) { return trackButton(t, 'subtitle'); }).join('') +
      (s.subtitleTracks.length ? '' : '<p class="empty">This video has no subtitles. Load a file below.</p>');
  }

  function updateDock(hasMedia) {
    var show = hasMedia && window.matchMedia('(max-width: 899px)').matches;
    $('#dock').hidden = !show;
    document.body.classList.toggle('has-dock', show);
  }
  window.addEventListener('resize', function () { updateDock(!!(app.player && app.player.media)); });

  function renderSpeeds() {
    var speeds = (app.info && app.info.speeds) || DEFAULT_SPEEDS;
    $('#speedGroup').innerHTML = speeds.map(function (sp) {
      return '<button data-act="speed" data-speed="' + sp + '">' + (sp === 1 ? '1×' : sp + '×') + '</button>';
    }).join('');
  }

  // ---------------------------------------------------------------- library
  function libraryIcon(item) { return item.category === 'AUDIO' ? '#i-music' : '#i-movie'; }

  function renderLibrary() {
    var list = $('#libraryList');
    if (!app.library.length) {
      list.innerHTML = '<p class="empty">No files yet. Upload a movie above and it will appear here.</p>';
    } else {
      list.innerHTML = app.library.map(function (item) {
        return '<div class="media-item" data-library-id="' + esc(item.id) + '">' +
          '<span class="media-icon"><svg class="ic"><use href="' + libraryIcon(item) + '"/></svg></span>' +
          '<span class="media-text"><span class="media-title">' + esc(item.title) + '</span>' +
          '<span class="media-sub">' + esc(fmtSize(item.sizeBytes) + ' · ' + fmtDate(item.modifiedAt) + ' · ' + item.id) + '</span></span>' +
          '<button class="icon-btn ghost" data-act="deleteLibrary" data-id="' + esc(item.id) + '" title="Delete"><svg class="ic"><use href="#i-trash"/></svg></button>' +
          '<button class="icon-btn play" data-act="playLibrary" data-id="' + esc(item.id) + '" title="Play on TV"><svg class="ic"><use href="#i-play"/></svg></button>' +
          '</div>';
      }).join('');
    }
    var used = app.library.reduce(function (a, i) { return a + i.sizeBytes; }, 0);
    var free = app.info ? app.info.freeBytes : null;
    $('#storageText').textContent = app.library.length + ' file' + (app.library.length === 1 ? '' : 's') + ' · ' + fmtSize(used) +
      (free != null ? ' used · ' + fmtSize(free) + ' free' : '');
    markCurrentLibraryItem();
  }

  function markCurrentLibraryItem() {
    var current = app.player && app.player.media && app.player.media.libraryId;
    document.querySelectorAll('[data-library-id]').forEach(function (el) {
      el.classList.toggle('current', el.dataset.libraryId === current);
    });
  }

  function renderRecent() {
    var list = $('#recentList');
    if (!app.recent.length) { list.innerHTML = '<p class="empty">Nothing played yet.</p>'; return; }
    list.innerHTML = app.recent.map(function (e) {
      var m = e.media;
      var pct = e.durationMs > 0 ? Math.min(100, (e.positionMs / e.durationMs) * 100) : 0;
      var sub = e.finished ? 'Watched' : (e.durationMs > 0 ? fmtTime(e.positionMs) + ' / ' + fmtTime(e.durationMs) : (m.kind === 'STREAM' ? 'Stream' : ''));
      sub += ' · ' + fmtDate(e.lastPlayedAt);
      return '<div class="media-item">' +
        '<span class="media-icon"><svg class="ic"><use href="' + (m.kind === 'STREAM' ? '#i-link' : '#i-movie') + '"/></svg></span>' +
        '<span class="media-text"><span class="media-title">' + esc(m.title) + '</span><span class="media-sub">' + esc(sub) + '</span>' +
        (pct > 0 && !e.finished ? '<span class="media-progress"><span data-pct="' + pct.toFixed(1) + '"></span></span>' : '') + '</span>' +
        '<button class="icon-btn ghost" data-act="removeRecent" data-id="' + esc(m.id) + '" title="Remove"><svg class="ic"><use href="#i-close"/></svg></button>' +
        '<button class="icon-btn play" data-act="playRecent" data-id="' + esc(m.id) + '" title="Play on TV"><svg class="ic"><use href="#i-play"/></svg></button>' +
        '</div>';
    }).join('');
    list.querySelectorAll('[data-pct]').forEach(function (el) { el.style.width = el.dataset.pct + '%'; });
  }

  // ---------------------------------------------------------------- play link
  function urlHistory() { try { return JSON.parse(store('reelay_urls') || '[]'); } catch (e) { return []; } }
  function rememberUrl(url) {
    var list = urlHistory().filter(function (u) { return u !== url; });
    list.unshift(url);
    store('reelay_urls', JSON.stringify(list.slice(0, 10)));
    renderUrlHistory();
  }
  function renderUrlHistory() {
    $('#urlHistory').innerHTML = urlHistory().map(function (u) { return '<option value="' + esc(u) + '">'; }).join('');
  }
  function parseHeaders(text) {
    var headers = {};
    text.split(/\r?\n/).forEach(function (line) {
      var i = line.indexOf(':');
      if (i > 0) { var k = line.slice(0, i).trim(), v = line.slice(i + 1).trim(); if (k) headers[k] = v; }
    });
    return headers;
  }
  function showUrlError(msg) { var el = $('#urlError'); el.hidden = !msg; el.textContent = msg || ''; }

  function submitUrl(ev) {
    ev.preventDefault();
    var url = $('#urlInput').value.trim();
    showUrlError('');
    if (!url) { showUrlError('Paste a link first.'); $('#urlInput').focus(); return; }
    if (!/^(https?|rtsp):\/\//i.test(url)) { showUrlError('Links must start with http://, https:// or rtsp://'); return; }
    var btn = $('#playUrlBtn');
    btn.classList.add('busy');
    btn.querySelector('span').textContent = 'Starting…';
    post('/api/play', {
      url: url,
      title: $('#titleInput').value.trim() || null,
      type: $('#typeInput').value,
      headers: parseHeaders($('#headersInput').value),
    }).then(function (res) {
      rememberUrl(url);
      toast('Playing “' + res.media.title + '” on the TV');
      $('#urlInput').value = '';
      $('#titleInput').value = '';
      updateUrlButtons();
    }).catch(function (e) { showUrlError(e.message); })
      .then(function () { btn.classList.remove('busy'); btn.querySelector('span').textContent = 'Play on TV'; });
  }

  function updateUrlButtons() {
    var has = !!$('#urlInput').value;
    $('#clearUrlBtn').hidden = !has;
    $('#pasteBtn').hidden = has || !(navigator.clipboard && navigator.clipboard.readText);
  }

  // ---------------------------------------------------------------- uploads
  function categorize(name) {
    var e = ext(name), info = app.info;
    var subs = (info && info.subtitleExtensions) || ['srt', 'vtt', 'ass', 'ssa', 'ttml', 'webvtt', 'dfxp'];
    var media = (info && info.mediaExtensions) || [];
    if (subs.indexOf(e) >= 0) return 'subtitle';
    if (!media.length || media.indexOf(e) >= 0) return 'media';
    return null;
  }

  function enqueueFiles(files, forceSubtitle) {
    Array.prototype.forEach.call(files, function (file) {
      var kind = forceSubtitle ? 'subtitle' : categorize(file.name);
      if (!kind || (forceSubtitle && categorize(file.name) !== 'subtitle')) {
        toast(file.name + ': unsupported file type', true);
        return;
      }
      app.uploads.unshift({ id: Math.random().toString(36).slice(2), file: file, kind: kind, loaded: 0, status: 'queued', error: null, xhr: null, startedAt: 0 });
    });
    renderUploads();
    pumpUploads();
  }

  function pumpUploads() {
    if (app.uploading) return;
    var next = null;
    for (var i = app.uploads.length - 1; i >= 0; i--) if (app.uploads[i].status === 'queued') { next = app.uploads[i]; break; }
    if (!next) return;
    app.uploading = true;
    uploadOne(next).then(function () { app.uploading = false; pumpUploads(); });
  }

  function uploadOne(item) {
    var isSub = item.kind === 'subtitle';
    if (isSub && !(app.player && app.player.media)) {
      item.status = 'error';
      item.error = 'Start a video first, then load its subtitles.';
      renderUploads();
      return Promise.resolve();
    }
    item.status = 'checking';
    renderUploads();
    return post('/api/upload/check', { name: item.file.name, size: item.file.size, subtitle: isSub }).then(function () {
      return new Promise(function (resolve) {
        if (item.status === 'cancelled') { resolve(); return; }
        var xhr = new XMLHttpRequest();
        item.xhr = xhr;
        item.status = 'uploading';
        item.startedAt = Date.now();
        xhr.open('POST', (isSub ? '/api/subtitle/upload' : '/api/upload') + '?name=' + encodeURIComponent(item.file.name));
        if (app.token) xhr.setRequestHeader('Authorization', 'Bearer ' + app.token);
        xhr.setRequestHeader('Content-Type', 'application/octet-stream');
        var progress = throttle(renderUploads, 200);
        xhr.upload.onprogress = function (e) { if (e.lengthComputable) { item.loaded = e.loaded; progress(); } };
        xhr.onload = function () {
          var data = null;
          try { data = JSON.parse(xhr.responseText); } catch (e) { /* ignore */ }
          if (xhr.status >= 200 && xhr.status < 300) {
            item.status = 'done';
            item.loaded = item.file.size;
            onUploaded(item, data || {});
          } else {
            item.status = 'error';
            item.error = (data && data.error) || ('Upload failed (' + xhr.status + ')');
            if (xhr.status === 401) showPair();
          }
          renderUploads();
          resolve();
        };
        xhr.onerror = function () { item.status = 'error'; item.error = 'Connection lost during upload.'; renderUploads(); resolve(); };
        xhr.onabort = function () { item.status = 'cancelled'; renderUploads(); resolve(); };
        xhr.send(item.file);
        renderUploads();
      });
    }).catch(function (e) {
      if (item.status !== 'cancelled') { item.status = 'error'; item.error = e.message; }
      renderUploads();
    });
  }

  function onUploaded(item, data) {
    if (item.kind === 'subtitle') { toast(data.message || 'Subtitle loaded'); return; }
    toast('Uploaded ' + (data.name || item.file.name));
    if ($('#playAfterUpload').checked && data.libraryId) {
      post('/api/play', { libraryId: data.libraryId }).catch(function (e) { toast(e.message, true); });
    }
  }

  function renderUploads() {
    var list = $('#uploadList');
    list.innerHTML = app.uploads.slice(0, 8).map(function (u) {
      var pct = u.file.size ? Math.floor((u.loaded / u.file.size) * 100) : 0;
      var meta = '', right = '';
      if (u.status === 'queued') meta = 'Waiting…';
      else if (u.status === 'checking') meta = 'Checking…';
      else if (u.status === 'uploading') {
        var secs = (Date.now() - u.startedAt) / 1000;
        var speed = secs > 0.5 ? u.loaded / secs : 0;
        var eta = speed > 0 ? (u.file.size - u.loaded) / speed : 0;
        meta = fmtSize(u.loaded) + ' of ' + fmtSize(u.file.size) + (speed ? ' · ' + fmtSize(speed) + '/s' : '');
        right = pct + '%' + (eta > 1 ? ' · ' + fmtTime(eta * 1000) + ' left' : '');
      } else if (u.status === 'done') { meta = 'Done · ' + fmtSize(u.file.size); right = '100%'; }
      else if (u.status === 'cancelled') meta = 'Cancelled';
      else if (u.status === 'error') meta = u.error || 'Failed';
      var active = u.status === 'uploading' || u.status === 'queued' || u.status === 'checking';
      return '<div class="upload-item ' + u.status + '">' +
        '<div class="upload-top"><span class="upload-name">' + esc(u.file.name) + '</span>' +
        '<button class="icon-btn ghost" data-act="' + (active ? 'cancelUpload' : 'dismissUpload') + '" data-id="' + u.id + '" title="' + (active ? 'Cancel' : 'Dismiss') + '"><svg class="ic"><use href="#i-close"/></svg></button></div>' +
        '<div class="bar"><span data-pct="' + (u.status === 'done' ? 100 : pct) + '"></span></div>' +
        '<div class="upload-meta"><span>' + esc(meta) + '</span><span>' + esc(right) + '</span></div></div>';
    }).join('');
    list.querySelectorAll('[data-pct]').forEach(function (el) { el.style.width = el.dataset.pct + '%'; });
  }

  window.addEventListener('beforeunload', function (e) {
    if (app.uploads.some(function (u) { return u.status === 'uploading'; })) { e.preventDefault(); e.returnValue = ''; }
  });

  // ---------------------------------------------------------------- actions
  function makeDefault() { return $('#makeDefault').checked; }
  var actions = {
    toggle: function () { cmd('/api/toggle'); },
    back10: function () { cmd('/api/seek', { offsetMs: -10000 }); },
    fwd10: function () { cmd('/api/seek', { offsetMs: 10000 }); },
    prev: function () { cmd('/api/previous'); },
    next: function () { cmd('/api/next'); },
    stop: function () { cmd('/api/stop'); },
    home: function () { cmd('/api/ui/home'); },
    showPlayer: function () { cmd('/api/ui/player'); },
    retry: function () { cmd('/api/retry'); },
    mute: function () { cmd('/api/mute', {}); },
    volUp: function () { cmd('/api/volume', { step: 1 }); },
    volDown: function () { cmd('/api/volume', { step: -1 }); },
    resize: function () { cmd('/api/resize', {}); },
    speed: function (b) { cmd('/api/speed', { speed: +b.dataset.speed }); },
    audio: function (b) { cmd('/api/audio/select', { id: b.dataset.id, makeDefault: makeDefault() }); },
    subtitle: function (b) { cmd('/api/subtitle/select', { id: b.dataset.id, makeDefault: makeDefault() }); },
    subOff: function () { cmd('/api/subtitle/disable', { makeDefault: makeDefault() }); },
    syncDelta: function (b) { cmd('/api/subtitle/offset', { deltaMs: +b.dataset.delta }); },
    syncReset: function () { cmd('/api/subtitle/offset', { offsetMs: 0 }); },
    sizeDelta: function (b) { cmd('/api/subtitle/size', { delta: +b.dataset.delta }); },
    sizeReset: function () { cmd('/api/subtitle/size', { scale: 1 }); },
    uploadSubtitle: function () { $('#subtitleInput').click(); },
    playLibrary: function (b) { post('/api/play', { libraryId: b.dataset.id }).then(function (r) { toast('Playing “' + r.media.title + '”'); }).catch(function (e) { toast(e.message, true); }); },
    deleteLibrary: function (b) {
      if (!window.confirm('Delete "' + b.dataset.id + '" from the TV?')) return;
      post('/api/library/delete', { id: b.dataset.id }).then(function () { toast('Deleted'); }).catch(function (e) { toast(e.message, true); });
    },
    playRecent: function (b) { post('/api/play', { recentId: b.dataset.id }).then(function (r) { toast('Playing “' + r.media.title + '”'); }).catch(function (e) { toast(e.message, true); }); },
    removeRecent: function (b) { cmd('/api/recent/remove', { id: b.dataset.id }); },
    cancelUpload: function (b) {
      var u = app.uploads.find(function (x) { return x.id === b.dataset.id; });
      if (!u) return;
      if (u.xhr) u.xhr.abort(); else { u.status = 'cancelled'; renderUploads(); }
    },
    dismissUpload: function (b) { app.uploads = app.uploads.filter(function (x) { return x.id !== b.dataset.id; }); renderUploads(); },
    tab: function (b) {
      var lib = b.dataset.tab === 'library';
      $('#tabLibrary').classList.toggle('active', lib);
      $('#tabRecent').classList.toggle('active', !lib);
      $('#libraryPane').hidden = !lib;
      $('#recentPane').hidden = lib;
    },
    paste: function () {
      navigator.clipboard.readText().then(function (t) { $('#urlInput').value = (t || '').trim(); updateUrlButtons(); $('#urlInput').focus(); })
        .catch(function () { toast('Clipboard access was blocked. Long-press the field and paste.', true); });
    },
    clearUrl: function () { $('#urlInput').value = ''; updateUrlButtons(); showUrlError(''); $('#urlInput').focus(); },
    fullscreen: function () {
      if (document.fullscreenElement) document.exitFullscreen(); else document.documentElement.requestFullscreen().catch(function () { /* ignore */ });
    },
  };

  // ---------------------------------------------------------------- bindings
  function bindUI() {
    document.addEventListener('click', function (e) {
      var b = e.target.closest('[data-act]');
      if (!b || b.disabled) return;
      e.preventDefault();
      haptic();
      var fn = actions[b.dataset.act];
      if (fn) fn(b);
    });

    $('#urlForm').addEventListener('submit', submitUrl);
    $('#urlInput').addEventListener('input', function () { updateUrlButtons(); showUrlError(''); });
    $('#pairForm').addEventListener('submit', function (e) {
      e.preventDefault();
      var pin = $('#pinInput').value.replace(/\D/g, '');
      if (pin.length < 4) { showPair('Enter the 4-digit PIN shown on the TV.'); return; }
      pair(pin);
    });

    var seek = $('#seekRange');
    seek.addEventListener('input', function () {
      app.seeking = true;
      setRangeFill(seek);
      var s = app.player;
      if (s && s.durationMs) $('#posText').textContent = fmtTime((seek.value / 1000) * s.durationMs);
    });
    seek.addEventListener('change', function () {
      var s = app.player;
      if (s && s.durationMs) cmd('/api/seek', { positionMs: Math.round((seek.value / 1000) * s.durationMs) });
      setTimeout(function () { app.seeking = false; }, 400);
    });

    var vol = $('#volumeRange');
    var sendVolume = throttle(function (v) { cmd('/api/volume', { volume: v }); }, 150);
    vol.addEventListener('input', function () {
      app.volumeDragging = true;
      setRangeFill(vol);
      $('#volText').textContent = vol.value;
      sendVolume(+vol.value);
    });
    vol.addEventListener('change', function () {
      cmd('/api/volume', { volume: +vol.value });
      setTimeout(function () { app.volumeDragging = false; }, 600);
    });

    $('#fileInput').addEventListener('change', function (e) { enqueueFiles(e.target.files); e.target.value = ''; });
    $('#subtitleInput').addEventListener('change', function (e) { enqueueFiles(e.target.files, true); e.target.value = ''; });

    var dz = $('#dropzone');
    dz.addEventListener('keydown', function (e) { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); $('#fileInput').click(); } });

    var dragDepth = 0;
    function hasFiles(e) { return e.dataTransfer && Array.prototype.indexOf.call(e.dataTransfer.types || [], 'Files') >= 0; }
    window.addEventListener('dragenter', function (e) { if (!hasFiles(e)) return; e.preventDefault(); dragDepth++; $('#dropOverlay').hidden = false; });
    window.addEventListener('dragover', function (e) { if (hasFiles(e)) e.preventDefault(); });
    window.addEventListener('dragleave', function () { dragDepth = Math.max(0, dragDepth - 1); if (!dragDepth) $('#dropOverlay').hidden = true; });
    window.addEventListener('drop', function (e) {
      if (!hasFiles(e)) return;
      e.preventDefault();
      dragDepth = 0;
      $('#dropOverlay').hidden = true;
      enqueueFiles(e.dataTransfer.files);
    });

    // Desktop keyboard shortcuts.
    document.addEventListener('keydown', function (e) {
      var tag = (e.target.tagName || '').toLowerCase();
      if (tag === 'input' || tag === 'textarea' || tag === 'select' || e.metaKey || e.ctrlKey || e.altKey) return;
      if (!$('#pairModal').hidden) return;
      var map = { ' ': 'toggle', k: 'toggle', ArrowLeft: 'back10', j: 'back10', ArrowRight: 'fwd10', l: 'fwd10', ArrowUp: 'volUp', ArrowDown: 'volDown', m: 'mute' };
      var act = map[e.key];
      if (!act) return;
      if (tag === 'button' && (e.key === ' ' || e.key === 'Enter')) return;
      e.preventDefault();
      actions[act]();
    });

    $('#fullscreenBtn').hidden = !document.fullscreenEnabled;
    renderSpeeds();
    renderUrlHistory();
    updateUrlButtons();
    renderLibrary();
    renderRecent();
  }

  // ---------------------------------------------------------------- boot
  function loadInfo() {
    return api('/api/info').then(function (info) {
      app.info = info;
      $('#deviceName').textContent = info.deviceName;
      $('#uploadLimits').textContent = 'Videos, music and subtitles · up to ' + fmtSize(info.maxUploadBytes) + ' · ' + fmtSize(info.freeBytes) + ' free on TV';
      renderSpeeds();
      if (app.player) render();
      return info;
    });
  }

  function boot() {
    bindUI();
    var params = new URLSearchParams(location.search);
    var pin = params.get('pair');
    if (pin) history.replaceState(null, '', location.pathname);

    (function start() {
      loadInfo().then(function (info) {
        if (info.pinRequired && !info.authorized) {
          if (app.token) { app.token = null; store('reelay_token', null); }
          if (pin) { var p = pin; pin = null; return pair(p); }
          setConn('offline', 'Not paired');
          showPair();
          return;
        }
        connect();
      }).catch(function (e) {
        setConn('offline');
        $('#deviceName').textContent = e.message;
        setTimeout(start, 3000);
      });
    })();
  }

  boot();
})();
