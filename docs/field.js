(() => {
  const { sweep: [period, origin, yTop, yBot], notes } = window.RUBATO_DEMO;
  const canvas = document.getElementById("field");
  const figure = canvas.parentElement;
  const ctx = canvas.getContext("2d");
  const song = document.getElementById("song");
  const sound = document.getElementById("sound");
  const still = matchMedia("(prefers-reduced-motion: reduce)");
  const END = 90000, LEAD = 2500, TAP = 0, HOLD = 1, LINE = 2, RADIUS = 0.06;
  const THEMES = {
    star: { font: "Outfit", judge: "#FFF1D6", tap: "#FFE27A", hold: "#7CC4FF", line: "#F28BA2", core: "#F3EEE6", perfect: "#FFD23F", halo: "#0F1430", outside: "rgb(0 0 0 / .38)" },
    snow: { font: "Josefin Sans", judge: "#34465F", tap: "#9B2746", hold: "#2160B0", line: "#3D2214", core: "#E0A02E", perfect: "#A85A00", halo: "#EEF2F7", outside: "rgb(52 68 98 / .13)" },
  };
  let theme = THEMES.star, width = 0, height = 0, field = { x: 0, y: 0, w: 0, h: 0 }, started = performance.now(), visible = true, frame = 0;

  const pass = t => Math.floor((t - origin) / period);
  const yOf = t => {
    const p = pass(t), f = (t - origin) / period - p;
    return yTop + (yBot - yTop) * (p % 2 === 0 ? f : 1 - f);
  };
  const lastOf = n => n[0] === HOLD ? n[1] + n[3] : n[0] === LINE ? n[3][n[3].length - 1][0] : n[1];
  const px = x => field.x + x * field.w;
  const py = y => field.y + y * field.h;

  function disc(x, y, r, color) {
    ctx.fillStyle = color;
    ctx.beginPath();
    ctx.arc(x, y, r, 0, Math.PI * 2);
    ctx.fill();
  }

  function ring(x, y, r, color, from, to) {
    ctx.strokeStyle = color;
    ctx.lineWidth = r * 0.14;
    ctx.lineCap = "round";
    ctx.beginPath();
    ctx.arc(x, y, r * 0.93, -Math.PI / 2 + from * Math.PI * 2, -Math.PI / 2 + to * Math.PI * 2);
    ctx.stroke();
  }

  function head(kind, x, y, r, color) {
    if (theme === THEMES.star) {
      disc(x, y, r * 0.68, color);
      disc(x, y, r * 0.24, theme.core);
      return;
    }
    if (kind === TAP) {
      for (let i = 0; i < 5; i++) {
        const a = -Math.PI / 2 + i * Math.PI * 0.4;
        disc(x + Math.cos(a) * r * 0.4, y + Math.sin(a) * r * 0.4, r * 0.38, color);
      }
      disc(x, y, r * 0.2, theme.core);
    } else if (kind === HOLD) {
      ctx.strokeStyle = color;
      ctx.lineWidth = r * 0.13;
      ctx.lineCap = "round";
      ctx.beginPath();
      for (let i = 0; i < 6; i++) {
        const a = -Math.PI / 2 + i * Math.PI / 3, c = Math.cos(a), s = Math.sin(a);
        ctx.moveTo(x, y);
        ctx.lineTo(x + c * r * 0.72, y + s * r * 0.72);
        for (const side of [-0.7, 0.7]) {
          ctx.moveTo(x + c * r * 0.42, y + s * r * 0.42);
          ctx.lineTo(x + c * r * 0.42 + Math.cos(a + side) * r * 0.26, y + s * r * 0.42 + Math.sin(a + side) * r * 0.26);
        }
      }
      ctx.stroke();
    } else {
      bird(x, y, r * 0.95, color);
    }
  }

  function bird(x, y, r, color) {
    ctx.fillStyle = color;
    ctx.beginPath();
    ctx.ellipse(x + r * 0.1, y + r * 0.12, r * 0.56, r * 0.42, 0.2, 0, Math.PI * 2);
    ctx.fill();
    disc(x - r * 0.32, y - r * 0.22, r * 0.32, color);
    ctx.beginPath();
    ctx.moveTo(x - r * 0.58, y - r * 0.32);
    ctx.lineTo(x - r * 0.84, y - r * 0.16);
    ctx.lineTo(x - r * 0.56, y - r * 0.06);
    ctx.moveTo(x + r * 0.5, y + r * 0.05);
    ctx.lineTo(x + r * 0.92, y - r * 0.12);
    ctx.lineTo(x + r * 0.86, y + r * 0.26);
    ctx.fill();
    disc(x - r * 0.38, y - r * 0.12, r * 0.1, "#EEF2F7");
  }

  function drawNote(n, now) {
    const [kind, t] = n, end = lastOf(n);
    if (now < t - period || now > end) return;
    const color = kind === TAP ? theme.tap : kind === HOLD ? theme.hold : theme.line;
    const age = Math.min(1, (now - (t - period)) / 150), r = RADIUS * field.h;
    const x = px(n[2]), y = py(yOf(t));
    ctx.globalAlpha = age * (pass(t) > pass(now) ? 0.35 : 1);

    if (kind === HOLD) {
      const down = pass(t) % 2 === 0, speed = (yBot - yTop) / period, w = 0.07 * field.h;
      const tail = yOf(t) + (down ? 1 : -1) * speed * n[3];
      const stop = down ? Math.min(1, tail) : Math.max(0, tail);
      const from = now > t ? (pass(now) === pass(t) ? yOf(now) : down ? yBot : yTop) : yOf(t);
      if (down ? from < stop : from > stop) {
        const a = py(from), b = py(stop), base = ctx.globalAlpha;
        ctx.fillStyle = color;
        ctx.globalAlpha = base * 0.35;
        ctx.fillRect(x - w / 2, Math.min(a, b), w, Math.abs(b - a));
        ctx.globalAlpha = base * 0.85;
        ctx.fillRect(x - w * 0.15, Math.min(a, b), w * 0.3, Math.abs(b - a));
        ctx.globalAlpha = base;
      }
    }

    if (kind === LINE) {
      const base = ctx.globalAlpha;
      ctx.strokeStyle = color;
      ctx.lineJoin = ctx.lineCap = "round";
      ctx.beginPath();
      ctx.moveTo(x, y);
      for (const [pt, dx] of n[3]) ctx.lineTo(px(dx), py(yOf(pt)));
      ctx.globalAlpha = base * 0.3;
      ctx.lineWidth = 0.025 * field.h;
      ctx.stroke();
      ctx.globalAlpha = base;
      ctx.lineWidth = 0.007 * field.h;
      ctx.stroke();
      for (const [pt, dx] of n[3]) theme === THEMES.star ? disc(px(dx), py(yOf(pt)), r * 0.45, color) : bird(px(dx), py(yOf(pt)), r * 0.5, color);
    }

    let hx = x, hy = y;
    if (kind === LINE && now > t) {
      let a = [t, n[2]];
      for (const b of n[3]) {
        if (now <= b[0]) { hx = px(a[1] + (b[1] - a[1]) * (now - a[0]) / (b[0] - a[0])); break; }
        a = b;
      }
      hy = py(yOf(now));
    }
    const size = r * (0.6 + 0.4 * age), base = ctx.globalAlpha;
    ctx.globalAlpha = base * 0.25;
    if (theme === THEMES.star) disc(hx, hy, size, color); else ring(hx, hy, size, color, 0, 1);
    ctx.globalAlpha = base;
    if (now <= t) ring(hx, hy, size, color, 0, Math.max(0.001, 1 - (t - now) / period));
    else if (kind === HOLD) ring(hx, hy, size, color, 0, Math.max(0.001, (end - now) / n[3]));
    head(kind, hx, hy, size, color);
  }

  function drawHit(n, now) {
    const age = (now - lastOf(n)) / 380;
    if (age < 0 || age > 1) return;
    const kind = n[0], r = RADIUS * field.h, t = kind === LINE ? lastOf(n) : n[1];
    const x = px(kind === LINE ? n[3][n[3].length - 1][1] : n[2]), y = py(yOf(t));
    ctx.globalAlpha = (1 - age) * 0.7;
    ring(x, y, r * (1 + age * 0.7), theme.perfect, 0, 1);
    for (let i = 0; i < 8; i++) {
      const a = i * Math.PI / 4 + 0.4, d = r * (0.7 + age * 0.8);
      disc(x + Math.cos(a) * d, y + Math.sin(a) * d, r * 0.07, theme.perfect);
    }
    ctx.globalAlpha = 1 - age * age;
    ctx.font = `600 ${field.h * 0.05}px "${theme.font}"`;
    ctx.textAlign = "center";
    ctx.lineJoin = "round";
    ctx.lineWidth = field.h * 0.01;
    ctx.strokeStyle = theme.halo;
    ctx.fillStyle = theme.perfect;
    const ty = y - r * (1.35 + age * 0.3);
    ctx.strokeText("Perfect", x, ty);
    ctx.fillText("Perfect", x, ty);
  }

  function draw(now) {
    ctx.clearRect(0, 0, width, height);
    ctx.globalAlpha = 1;
    ctx.fillStyle = theme.outside;
    ctx.fillRect(0, 0, width, py(yTop));
    ctx.fillRect(0, py(yBot), width, height);
    const y = py(yOf(now)), glow = field.h * 0.018;
    ctx.fillStyle = theme.judge;
    ctx.globalAlpha = 0.18;
    ctx.fillRect(0, y - glow, width, glow * 2);
    ctx.globalAlpha = 1;
    ctx.fillRect(0, y - field.h * 0.003, width, field.h * 0.006);
    for (let i = notes.length - 1; i >= 0; i--) drawNote(notes[i], now);
    for (const n of notes) drawHit(n, now);
    ctx.globalAlpha = 1;
  }

  const clock = () => song.paused ? (performance.now() - started) % (END + LEAD) - LEAD : song.currentTime * 1000;

  function loop() {
    frame = 0;
    if (!song.paused && song.currentTime * 1000 > END) stop();
    draw(clock());
    if (visible && (!still.matches || !song.paused)) frame = requestAnimationFrame(loop);
  }
  function wake() { if (!frame) frame = requestAnimationFrame(loop); }

  function resize() {
    const ratio = Math.min(devicePixelRatio || 1, 2);
    width = canvas.clientWidth;
    height = canvas.clientHeight;
    canvas.width = width * ratio;
    canvas.height = height * ratio;
    ctx.setTransform(ratio, 0, 0, ratio, 0, 0);
    const h = Math.min(height, width * 9 / 16), w = h * 16 / 9;
    field = { x: (width - w) / 2, y: (height - h) / 2, w, h };
    if (still.matches) started = performance.now() - LEAD - 3900;
    wake();
  }

  function stop() {
    started = performance.now() - LEAD - song.currentTime * 1000;
    song.pause();
  }
  function label(playing) {
    sound.setAttribute("aria-pressed", playing);
    sound.querySelector("span").textContent = playing ? "停止" : "播放音樂";
    wake();
  }
  sound.addEventListener("click", () => {
    if (!song.paused) return stop();
    song.currentTime = 0;
    song.play().catch(() => label(false));
  });
  song.addEventListener("playing", () => label(true));
  song.addEventListener("pause", () => label(false));
  for (const input of document.querySelectorAll("[name=theme]")) {
    input.addEventListener("change", () => {
      theme = THEMES[input.value];
      figure.classList.toggle("snowy", input.value === "snow");
      document.fonts.load(`600 20px "${theme.font}"`);
      wake();
    });
  }
  new IntersectionObserver(([e]) => { visible = e.isIntersecting; if (visible) wake(); }).observe(canvas);
  new ResizeObserver(resize).observe(canvas);
  still.addEventListener("change", resize);
})();
