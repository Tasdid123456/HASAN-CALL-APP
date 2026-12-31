/**
 * 12. hasan_mick_core.js
 * 𝗛𝗔𝗦𝗔𝗡 𝗠𝗜𝗖𝗞 — Core Voice Engine (Always-On Android WebView Engine)
 * Automatically applies high-gain preamp boost, low-cut filter, voice presence EQ,
 * compression & protected output limiting on every Messenger audio/video call.
 */
(function () {
  if (window.__HASAN_MICK_CORE_INSTALLED__) return;
  window.__HASAN_MICK_CORE_INSTALLED__ = true;

  var CONFIG = {
    engineName: '𝗛𝗔𝗦𝗔𝗡 𝗠𝗜𝗖𝗞',
    enabled: true,
    preampGain: 8.50,
    lowCutHz: 175,
    presenceBoostDb: 10.5,
    compressorThresholdDb: -10.0,
    limiterCeilingDb: -1.9,
    alwaysOnInCall: true
  };

  window.__HASAN_MICK_CONFIG__ = CONFIG;

  function buildHasanMickGraph(ctx, sourceNode) {
    var lowCut = ctx.createBiquadFilter();
    lowCut.type = 'highpass';
    lowCut.frequency.value = CONFIG.lowCutHz;

    var presence = ctx.createBiquadFilter();
    presence.type = 'peaking';
    presence.frequency.value = 2600;
    presence.Q.value = 1.1;
    presence.gain.value = CONFIG.presenceBoostDb;

    var preamp = ctx.createGain();
    preamp.gain.value = CONFIG.enabled ? CONFIG.preampGain : 1.0;

    var compressor = ctx.createDynamicsCompressor();
    compressor.threshold.value = CONFIG.compressorThresholdDb;
    compressor.knee.value = 12;
    compressor.ratio.value = 8;
    compressor.attack.value = 0.003;
    compressor.release.value = 0.14;

    var limiter = ctx.createDynamicsCompressor();
    limiter.threshold.value = CONFIG.limiterCeilingDb;
    limiter.knee.value = 0;
    limiter.ratio.value = 20;
    limiter.attack.value = 0.001;
    limiter.release.value = 0.05;

    sourceNode.connect(lowCut);
    lowCut.connect(presence);
    presence.connect(preamp);
    preamp.connect(compressor);
    compressor.connect(limiter);

    return { out: limiter, preamp: preamp, ctx: ctx };
  }

  if (navigator.mediaDevices && typeof navigator.mediaDevices.getUserMedia === 'function') {
    var originalGetUserMedia = navigator.mediaDevices.getUserMedia.bind(navigator.mediaDevices);

    function getSharedAudioContext() {
      var AudioCtx = window.AudioContext || window.webkitAudioContext;
      if (!window.__HASAN_MICK_AUDIO_CTX__ || window.__HASAN_MICK_AUDIO_CTX__.state === 'closed') {
        window.__HASAN_MICK_AUDIO_CTX__ = new AudioCtx({ latencyHint: 'interactive' });
      }
      if (window.__HASAN_MICK_AUDIO_CTX__.state === 'suspended') {
        window.__HASAN_MICK_AUDIO_CTX__.resume().catch(function () {});
      }
      return window.__HASAN_MICK_AUDIO_CTX__;
    }

    // Shared 4-Box HD PCM Broadcast Receiver (fed simultaneously by HasanMickMicHub.java)
    var sharedDest = null;
    var sharedNextTime = 0;

    function ensureSharedBroadcastDest() {
      var ctx = getSharedAudioContext();
      if (!sharedDest) {
        var inputGain = ctx.createGain();
        inputGain.gain.value = 1.0;

        var presence = ctx.createBiquadFilter();
        presence.type = 'peaking';
        presence.frequency.value = 2600;
        presence.Q.value = 1.1;
        presence.gain.value = Math.min(8, CONFIG.presenceBoostDb);

        var compressor = ctx.createDynamicsCompressor();
        compressor.threshold.value = -16;
        compressor.knee.value = 12;
        compressor.ratio.value = 6;
        compressor.attack.value = 0.003;
        compressor.release.value = 0.12;

        var limiter = ctx.createDynamicsCompressor();
        limiter.threshold.value = CONFIG.limiterCeilingDb;
        limiter.knee.value = 0;
        limiter.ratio.value = 20;
        limiter.attack.value = 0.001;
        limiter.release.value = 0.05;

        sharedDest = ctx.createMediaStreamDestination();
        inputGain.connect(presence);
        presence.connect(compressor);
        compressor.connect(limiter);
        limiter.connect(sharedDest);
        window.__HASAN_MICK_SHARED_INPUT__ = inputGain;
      }
      return { ctx: ctx, dest: sharedDest, input: window.__HASAN_MICK_SHARED_INPUT__ };
    }

    window.__HASAN_MICK_FEED_PCM__ = function (base64Pcm, sampleRate) {
      if (!CONFIG.enabled || !base64Pcm) return;
      try {
        var hub = ensureSharedBroadcastDest();
        var ctx = hub.ctx;
        var bin = atob(base64Pcm);
        var len = bin.length >> 1;
        if (len <= 0) return;

        var buf = ctx.createBuffer(1, len, sampleRate || 24000);
        var ch = buf.getChannelData(0);
        for (var i = 0; i < len; i++) {
          var lo = bin.charCodeAt(i * 2);
          var hi = bin.charCodeAt(i * 2 + 1);
          var sample = (hi << 8) | lo;
          if (sample >= 0x8000) sample -= 0x10000;
          ch[i] = sample / 32768.0;
        }

        var src = ctx.createBufferSource();
        src.buffer = buf;
        src.connect(hub.input);

        var now = ctx.currentTime;
        if (sharedNextTime < now || sharedNextTime - now > 0.18) {
          sharedNextTime = now + 0.05;
        }
        src.start(sharedNextTime);
        sharedNextTime += buf.duration;
        window.__HASAN_MICK_SHARED_MIC_ACTIVE__ = true;
      } catch (e) {}
    };

    navigator.mediaDevices.getUserMedia = function (constraints) {
      // Use unified native 4-box HD mic hub when available so all 4 boxes send identical boosted voice
      if (
        CONFIG.enabled &&
        constraints &&
        constraints.audio &&
        window.HasanMickNative &&
        typeof window.HasanMickNative.requestSharedMic === 'function'
      ) {
        try {
          var started = window.HasanMickNative.requestSharedMic();
          if (started) {
            var hub = ensureSharedBroadcastDest();
            var sharedTracks = hub.dest.stream.getAudioTracks();
            if (sharedTracks && sharedTracks.length > 0) {
              var out = new MediaStream();
              sharedTracks.forEach(function (t) { out.addTrack(t.clone ? t.clone() : t); });
              if (constraints.video) {
                return originalGetUserMedia({ video: constraints.video, audio: false })
                  .then(function (vStream) {
                    vStream.getVideoTracks().forEach(function (vt) { out.addTrack(vt); });
                    return out;
                  })
                  .catch(function () { return out; });
              }
              return Promise.resolve(out);
            }
          }
        } catch (hubErr) {}
      }

      return originalGetUserMedia(constraints).then(function (rawStream) {
        if (!CONFIG.enabled || !constraints || !constraints.audio) return rawStream;
        try {
          var ctx = getSharedAudioContext();
          var source = ctx.createMediaStreamSource(rawStream);
          var chain = buildHasanMickGraph(ctx, source);
          var dest = ctx.createMediaStreamDestination();
          chain.out.connect(dest);

          var audioTracks = dest.stream.getAudioTracks();
          if (!audioTracks || audioTracks.length === 0) return rawStream;

          var outputStream = new MediaStream();
          audioTracks.forEach(function (t) { outputStream.addTrack(t); });
          rawStream.getVideoTracks().forEach(function (t) { outputStream.addTrack(t); });

          window.__HASAN_MICK_ACTIVE_NODES__ = chain;
          if (window.HasanMickNative && window.HasanMickNative.onCallDetected) {
            window.HasanMickNative.onCallDetected(true);
          }
          return outputStream;
        } catch (err) {
          return rawStream;
        }
      });
    };
  }
})();
