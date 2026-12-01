window.AnalysisPreview = (() => {
  'use strict';

  async function sameFile(file, expected) {
    if (!/^[0-9a-f]{64}$/i.test(expected) || file.size > 100 * 1024 * 1024) return false;
    const bytes = await crypto.subtle.digest('SHA-256', await file.arrayBuffer());
    const actual = Array.from(new Uint8Array(bytes), value => value.toString(16).padStart(2, '0')).join('');
    return actual === expected.toLowerCase();
  }

  function waitFor(media, event, signal, start) {
    return new Promise((resolve, reject) => {
      function cleanup() {
        media.removeEventListener(event, done);
        media.removeEventListener('error', failed);
        signal.removeEventListener('abort', aborted);
      }
      function done() { cleanup(); resolve(); }
      function failed() { cleanup(); reject(new Error('浏览器无法读取此素材。')); }
      function aborted() { cleanup(); reject(new Error('已取消读取素材。')); }
      if (signal.aborted) { aborted(); return; }
      media.addEventListener(event, done, { once: true });
      media.addEventListener('error', failed, { once: true });
      signal.addEventListener('abort', aborted, { once: true });
      try { start(); } catch { failed(); }
    });
  }

  function paint(canvas, source, width, height, markers) {
    if (!width || !height || width * height > 20_000_000) throw new Error('无法读取分析画面。');
    const scale = Math.min(1, 1440 / Math.max(width, height));
    canvas.width = Math.round(width * scale);
    canvas.height = Math.round(height * scale);
    const ctx = canvas.getContext('2d');
    ctx.drawImage(source, 0, 0, canvas.width, canvas.height);
    const fontSize = Math.max(18, Math.round(canvas.width * 0.02));
    ctx.font = '600 ' + fontSize + 'px system-ui, "Segoe UI Emoji", sans-serif';
    ctx.lineWidth = Math.max(2, fontSize / 8);
    ctx.textBaseline = 'middle';
    for (const marker of markers) {
      const [left, top, right, bottom] = marker.box.map(coordinate => coordinate * scale);
      if (left < 0 || top < 0 || right > canvas.width + 1 || bottom > canvas.height + 1) continue;
      const labelWidth = Math.min(canvas.width, ctx.measureText(marker.label).width + 12);
      const labelHeight = fontSize + 6;
      const x = Math.max(0, Math.min(left, canvas.width - labelWidth));
      const y = top >= labelHeight ? top - labelHeight : Math.min(bottom, canvas.height - labelHeight);
      ctx.strokeStyle = marker.color;
      ctx.strokeRect(left, top, right - left, bottom - top);
      ctx.fillStyle = marker.color;
      ctx.fillRect(x, y, labelWidth, labelHeight);
      ctx.fillStyle = '#fff';
      ctx.fillText(marker.label, x + 6, y + labelHeight / 2, Math.max(1, labelWidth - 12));
    }
  }

  async function draw(canvas, file, frame, signal) {
    const url = URL.createObjectURL(file);
    const video = file.type === 'video/mp4' || /\.mp4$/i.test(file.name);
    const media = document.createElement(video ? 'video' : 'img');
    try {
      await RequestDeadline.run(async decode => {
        await waitFor(media, video ? 'loadeddata' : 'load', decode, () => {
          if (video) media.preload = 'auto';
          media.src = url;
        });
        if (video && Math.abs(media.currentTime - frame.time) > 0.001) {
          if (frame.time > media.duration) throw new Error('素材缺少对应的分析时间点。');
          await waitFor(media, 'seeked', decode, () => { media.currentTime = frame.time; });
        }
      }, 10000, '读取分析画面超时，请重试。', signal);
      if (signal.aborted) return;
      paint(canvas, media, video ? media.videoWidth : media.naturalWidth,
        video ? media.videoHeight : media.naturalHeight, frame.markers);
    } finally {
      media.removeAttribute('src');
      if (video) media.load();
      URL.revokeObjectURL(url);
    }
  }

  return { sameFile, draw };
})();
