// 小艾 · Live2D 舞台
// 只做一件事：把一套 Cubism 模型渲染到透明画布上，并且让它「活着」——
// 头部轻摆、定时眨眼、被点有反应、睡觉会闭眼低头。
// 所有参数写入集中在这一个 ticker 里，避免动作/眨眼/呼吸互相覆盖。
(function () {
  'use strict';
  var errBox = document.getElementById('err');
  var fatal = false;

  function fail(e) {
    fatal = true;
    var msg = 'ERR ' + ((e && (e.message || e.type)) || e);
    if (errBox) { errBox.style.display = 'block'; errBox.textContent = msg + '\n' + (e && e.stack ? String(e.stack).slice(0, 600) : ''); }
    try { document.title = msg; } catch (_) {}
  }
  window.onerror = function (m, s, l, c, e) { fail(e || m); return false; };
  window.onunhandledrejection = function (ev) { fail(ev && ev.reason); };

  var modelUrl = new URLSearchParams(location.search).get('m');
  if (!modelUrl) { fail('缺少模型路径'); return; }

  var app = null, model = null, t = 0, blinkWait = 2.0, blinkT = -1, sleeping = false, happyT = -1, busy = false;

  function core() { return model && model.internalModel && model.internalModel.coreModel; }
  function set(id, v) { try { core().setParameterValueById(id, v); } catch (_) {} }

  function fit() {
    if (!model || !app) return;
    var w = app.screen.width, h = app.screen.height;
    var im = model.internalModel || {};
    var mw = im.width || model.width || 0, mh = im.height || model.height || 0;
    if (!mw || !mh) {
      var b = null; try { b = model.getLocalBounds(); } catch (_) {}
      mw = (b && b.width) || 1; mh = (b && b.height) || 1;
    }
    // 高优先：撑满高度；太宽就按宽度收
    var s = Math.min(h / mh * 0.98, w / mw * 0.98);
    if (!isFinite(s) || s <= 0) s = 1;
    model.scale.set(s);
    try { model.anchor.set(0.5, 1); } catch (_) { model.pivot.set(mw / 2, mh); }
    model.position.set(w / 2, h);
  }

  function boot() {
    try {
      // mipmap 在部分安卓 WebView 上会把贴图搞成不完整纹理（一整片黑），桌宠尺寸用不上它
      try {
        if (PIXI.MIPMAP_MODES) PIXI.settings.MIPMAP_TEXTURES = PIXI.MIPMAP_MODES.OFF;
        else if (PIXI.MIPMAP_MODES === undefined && PIXI.settings) PIXI.settings.MIPMAP_TEXTURES = 0;
      } catch (_) {}
      PIXI.live2d.Live2DModel.registerTicker(PIXI.Ticker);
      app = new PIXI.Application({
        backgroundAlpha: 0,
        antialias: false,
        autoStart: true,
        resizeTo: window,
        resolution: Math.min(window.devicePixelRatio || 1, 2),
        powerPreference: 'high-performance',
      });
      document.body.appendChild(app.view);
    } catch (e) { fail(e); return; }

    PIXI.live2d.Live2DModel.from(modelUrl, { autoInteract: false }).then(function (m) {
      model = m;
      app.stage.addChild(model);
      fit();
      // 贴图是黑块的最大嫌疑：模型能画说明网格没问题，颜色全靠这几张图
      try {
        var good = 0, tot = 0, size = '';
        (model.textures || []).forEach(function (tx) {
          tot++;
          if (tx && tx.valid) {
            good++;
            if (!size && tx.baseTexture) size = (tx.baseTexture.realWidth || 0) + 'x' + (tx.baseTexture.realHeight || 0);
          }
        });
        var gl = 'WebGL?';
        try { gl = (app.renderer.context.webGLVersion === 2) ? 'WebGL2' : 'WebGL1'; } catch (_) {}
        console.log('L2DSTAT 贴图 ' + good + '/' + tot + ' 有效' + (size ? ' · ' + size : '') + ' · ' + gl);
        if (good < tot) console.log('L2DWARN 贴图没加载成功 ' + (tot - good) + '/' + tot + '，模型会变成黑影');
      } catch (_) {}
      window.addEventListener('resize', function () { try { app.renderer.resize(window.innerWidth, window.innerHeight); } catch (_) {} fit(); });
      document.title = 'OK';
      app.ticker.add(tick);
    }).catch(fail);
  }

  function tick() {
    if (!model || fatal) return;
    var dt = Math.min((app.ticker.deltaMS || 16) / 1000, 0.1);
    t += dt;

    // 头部轻摆 + 身体微晃（睡着时低头、幅度变小）
    var k = (sleeping ? 0.35 : 1) * (busy ? 0.55 : 1);
    set('ParamAngleX', Math.sin(t * 0.55) * 7 * k);
    set('ParamAngleY', (sleeping ? -6 : Math.sin(t * 0.41) * 5) - (busy ? 3 : 0));
    set('ParamAngleZ', Math.sin(t * 0.23) * 1.5 * k);
    set('ParamBodyAngleX', Math.sin(t * 0.55) * 2.2 * k);
    if (happyT > 0) {
      happyT -= dt;
      set('ParamAngleZ', Math.sin(t * 18) * 5);
      if (happyT <= 0) set('ParamAngleZ', 0);
    }

    // 眨眼：睡着常闭；醒着每 2.5–6 秒眨一次，单次 160ms
    if (sleeping) {
      set('ParamEyeLOpen', 0); set('ParamEyeROpen', 0);
    } else if (blinkT >= 0) {
      blinkT += dt;
      var p = blinkT / 0.16;
      var open = p < 0.45 ? 1 - p / 0.45 : Math.min(1, (p - 0.45) / 0.35);
      set('ParamEyeLOpen', open); set('ParamEyeROpen', open);
      if (p >= 0.8) { blinkT = -1; set('ParamEyeLOpen', 1); set('ParamEyeROpen', 1); }
    } else {
      set('ParamEyeLOpen', 1); set('ParamEyeROpen', 1);
      blinkWait -= dt;
      if (blinkWait <= 0) { blinkT = 0; blinkWait = 2.5 + Math.random() * 3.5; }
    }
  }

  window.pet = {
    // 被点：优先播模型自带的动作（任意非 Idle 组），没有就晃一下
    tap: function () {
      if (!model) return;
      try {
        var mm = model.internalModel.motionManager || {};
        var defs = mm.definitions || mm.groups || {};
        var groups = Object.keys(defs).filter(function (g) { return !/^idle$/i.test(g) && defs[g] && defs[g].length; });
        if (groups.length) {
          var g = groups[Math.floor(Math.random() * groups.length)];
          model.motion(g, 0, (PIXI.live2d.MotionPriority && PIXI.live2d.MotionPriority.NORMAL) || 2);
        } else {
          happyT = 0.6;
        }
      } catch (e) { happyT = 0.6; }
    },
    // 睡觉开关
    sleep: function (on) {
      sleeping = !!on;
      if (!sleeping) { blinkWait = 1.2; }
      try { if (!sleeping && model) model.motion('Idle', 0, 1); } catch (_) {}
    },
    // 小艾在忙着生成：头低一点，晃得小一点
    busy: function (b) { busy = !!b; },
    // 只换状态（留给以后接表情）
    state: function (s) { sleeping = (s === 'sleep'); },
  };

  boot();
})();
