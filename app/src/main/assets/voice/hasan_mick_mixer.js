/**
 * 13. hasan_mick_mixer.js
 * 𝗛𝗔𝗦𝗔𝗡 𝗠𝗜𝗖𝗞 — All-Frames Audio Mixer & Speaker Booster
 * Chains directly after hasan_mick_core.js for extra mic loudness,
 * background audio mixing, and loud incoming call speaker output.
 */
(function () {
  if (window.__HASAN_MICK_MIXER_INSTALLED__) return;
  window.__HASAN_MICK_MIXER_INSTALLED__ = true;

  var CONFIG = {
    engineName: '𝗛𝗔𝗦𝗔𝗡 𝗠𝗜𝗖𝗞 Mixer',
    enabled: true,
    micMixLevel: 2.95,
    backgroundAudioLevel: 1.80,
    loudnessBoostDb: 18.0,
    stereoWidth: 50,
    allFramesInject: true,
    alwaysOnInCall: true
  };

  window.__HASAN_MICK_MIXER_CONFIG__ = CONFIG;

  function dbToLinear(db) {
    return Math.pow(10, db / 20);
  }

  function getSharedSpeakerChain() {
    var AudioCtx = window.AudioContext || window.webkitAudioContext;
    if (!window.__HASAN_MICK_SPEAKER_CTX__ || window.__HASAN_MICK_SPEAKER_CTX__.state === 'closed') {
      var ctx = new AudioCtx();
      var gain = ctx.createGain();
      gain.gain.value = Math.min(4.0, dbToLinear(CONFIG.loudnessBoostDb * 0.5));
      var limiter = ctx.createDynamicsCompressor();
      limiter.threshold.value = -1.0;
      limiter.ratio.value = 18;
      gain.connect(limiter);
      limiter.connect(ctx.destination);
      window.__HASAN_MICK_SPEAKER_CTX__ = ctx;
      window.__HASAN_MICK_SPEAKER_GAIN = gain;
    }
    if (window.__HASAN_MICK_SPEAKER_CTX__.state === 'suspended') {
      window.__HASAN_MICK_SPEAKER_CTX__.resume().catch(function () {});
    }
    return {
      ctx: window.__HASAN_MICK_SPEAKER_CTX__,
      gain: window.__HASAN_MICK_SPEAKER_GAIN
    };
  }

  function boostIncomingMedia(el) {
    if (!CONFIG.enabled || el.__hasanMickBoosted) return;
    el.__hasanMickBoosted = true;
    try {
      el.volume = 1.0;
      var chain = getSharedSpeakerChain();
      var src = chain.ctx.createMediaElementSource(el);
      src.connect(chain.gain);
    } catch (e) {
      el.volume = 1.0;
    }
  }

  var observer = new MutationObserver(function () {
    document.querySelectorAll('audio,video').forEach(boostIncomingMedia);
  });

  if (document.documentElement) {
    observer.observe(document.documentElement, { childList: true, subtree: true });
  }

  // Avoid double-wrapping getUserMedia when hasan_mick_core.js is already active
  // (prevents crackling or dropped WebRTC tracks during live Messenger calls)
  if (!window.__HASAN_MICK_CORE_INSTALLED__ && navigator.mediaDevices && typeof navigator.mediaDevices.getUserMedia === 'function') {
    var prevGUM = navigator.mediaDevices.getUserMedia.bind(navigator.mediaDevices);

    navigator.mediaDevices.getUserMedia = function (constraints) {
      return prevGUM(constraints).then(function (stream) {
        if (!CONFIG.enabled || !constraints || !constraints.audio) return stream;
        try {
          var AudioCtx = window.AudioContext || window.webkitAudioContext;
          var ctx = new AudioCtx({ latencyHint: 'interactive' });
          var src = ctx.createMediaStreamSource(stream);
          var micGain = ctx.createGain();
          micGain.gain.value = CONFIG.micMixLevel;

          var softLimiter = ctx.createDynamicsCompressor();
          softLimiter.threshold.value = -1.2;
          softLimiter.ratio.value = 20;

          var dest = ctx.createMediaStreamDestination();
          src.connect(micGain);
          micGain.connect(softLimiter);
          softLimiter.connect(dest);

          var merged = new MediaStream();
          dest.stream.getAudioTracks().forEach(function (t) { merged.addTrack(t); });
          stream.getVideoTracks().forEach(function (t) { merged.addTrack(t); });
          window.__HASAN_MICK_MIXER_ACTIVE__ = true;
          return merged;
        } catch (err) {
          return stream;
        }
      });
    };
  } else {
    window.__HASAN_MICK_MIXER_ACTIVE__ = true;
    if (window.__HASAN_MICK_ACTIVE_NODES__ && window.__HASAN_MICK_ACTIVE_NODES__.preamp) {
      var coreGain = (window.__HASAN_MICK_CONFIG__ && window.__HASAN_MICK_CONFIG__.preampGain) || 1.0;
      window.__HASAN_MICK_ACTIVE_NODES__.preamp.gain.value = Math.max(coreGain, CONFIG.micMixLevel);
    }
  }
})();
