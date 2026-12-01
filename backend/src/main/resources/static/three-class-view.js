(function (root) {
  'use strict';
  const labels = { engaged: '投入', confused: '困惑', bored: '无聊', unknown: '无法判断' };
  const emoji = { engaged: '🙂', confused: '🤔', bored: '😴', unknown: '—' };
  const colors = { engaged: '#315f49', confused: '#98601d', bored: '#546179', unknown: '#54685e' };
  function present(analysis) {
    if (!analysis || !analysis.summary || !Array.isArray(analysis.tracks)) return null;
    const summary = analysis.summary;
    return {
      counts: Object.keys(labels).map(code => ({ code, label: labels[code], count: summary.counts[code] })),
      total: summary.total_tracks,
      classified: summary.classified_tracks,
      coverage: summary.coverage,
      tracks: analysis.tracks.map(track => ({
        position: track.track_id + 1, label: labels[track.label], validFrames: track.valid_frames,
      })),
    };
  }
  function symbol(code) {
    return Object.hasOwn(labels, code) ? emoji[code] + ' ' + labels[code] : '';
  }
  function distribution(counts) {
    const items = counts.filter(item => item.code !== 'unknown').map(item => ({ ...item, color: colors[item.code] }));
    const total = items.reduce((sum, item) => sum + item.count, 0);
    let end = 0;
    const slices = items.filter(item => item.count > 0).map(item => {
      const start = end;
      end += item.count;
      return `${item.color} ${start / total * 100}% ${end / total * 100}%`;
    });
    return { items, fill: slices.length ? `conic-gradient(${slices.join(', ')})` : '' };
  }
  function previewFrame(result) {
    const tracks = new Map((result?.three_class_analysis?.tracks || []).map(track => [track.track_id, track]));
    const frames = new Map();
    for (const observation of result?.observations || []) {
      const track = tracks.get(observation.track_id);
      const { bbox: box, time_seconds: time } = observation;
      if (!track || !Object.hasOwn(labels, track.label) || !Number.isFinite(time) || time < 0 ||
          !Array.isArray(box) || box.length !== 4 || !box.every(Number.isFinite) ||
          box[2] <= box[0] || box[3] <= box[1]) continue;
      if (!frames.has(time)) frames.set(time, { time, classified: 0, markers: [] });
      const frame = frames.get(time);
      const code = observation.quality === 'VALID_FACE' ? track.label : 'unknown';
      if (code !== 'unknown') frame.classified++;
      frame.markers.push({ box, code, label: symbol(code), color: colors[code] });
    }
    return [...frames.values()].sort((a, b) => b.classified - a.classified ||
      b.markers.length - a.markers.length || a.time - b.time)[0] || null;
  }
  const api = { present, symbol, distribution, previewFrame };
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  else root.ThreeClassView = api;
})(typeof globalThis === 'undefined' ? this : globalThis);
