// 1枚のパネルを2Dキャンバスに描いて、WebGLのテクスチャにする。
// 文字はキャンバスに描く。3Dの文字を扱うライブラリは入れない。

const W = 512;   // テクスチャの大きさ。Questの解像度で、1.5m先でも読める
const H = 640;

const COLOR = {
  back: "#171a1f",
  backStale: "#141414",
  edge: "#2f343c",
  title: "#e8e6e3",
  label: "#9aa0a8",
  value: "#f3f1ee",
  unit: "#9aa0a8",
  foot: "#767c85",
  note: "#e7c88a",
  ok: "#8fce9b",
  warn: "#e7c88a",
  error: "#e7a3a3",
};
const LEVEL_COLOR = [COLOR.ok, COLOR.warn, COLOR.error, COLOR.foot];

export class Panel {
  constructor(gl) {
    this.gl = gl;
    this.canvas = new OffscreenCanvas(W, H);
    this.ctx = this.canvas.getContext("2d");
    this.texture = gl.createTexture();
    this.signature = null;
    gl.bindTexture(gl.TEXTURE_2D, this.texture);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);
  }

  /** 中身が変わったときだけ描き直して、GPUに送る。 */
  update(data) {
    const signature = JSON.stringify(data);
    if (signature === this.signature) return;
    this.signature = signature;
    this.draw(data);
    const gl = this.gl;
    gl.bindTexture(gl.TEXTURE_2D, this.texture);
    gl.pixelStorei(gl.UNPACK_FLIP_Y_WEBGL, true);
    gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, this.canvas);
  }

  draw(p) {
    const c = this.ctx;
    const stale = p.state === "stale";
    c.clearRect(0, 0, W, H);

    roundRect(c, 4, 4, W - 8, H - 8, 28);
    c.fillStyle = stale ? COLOR.backStale : COLOR.back;
    c.fill();
    c.lineWidth = 3;
    c.strokeStyle = p.level ? LEVEL_COLOR[p.level] : COLOR.edge;
    c.stroke();

    c.textBaseline = "alphabetic";
    c.fillStyle = stale ? COLOR.foot : COLOR.title;
    c.font = "600 42px system-ui, sans-serif";
    c.fillText(p.title, 34, 74);

    c.fillStyle = COLOR.foot;
    c.font = "24px system-ui, sans-serif";
    c.textAlign = "right";
    c.fillText(p.topic, W - 34, 74);
    c.textAlign = "left";

    c.strokeStyle = COLOR.edge;
    c.lineWidth = 2;
    line(c, 30, 96, W - 30, 96);

    // 値の行
    let y = 152;
    for (const row of p.rows.slice(0, 6)) {
      c.fillStyle = COLOR.label;
      c.font = "28px system-ui, sans-serif";
      c.fillText(row.label, 34, y);

      c.textAlign = "right";
      const unitWidth = row.unit ? measure(c, row.unit, "26px system-ui, sans-serif") + 10 : 0;
      c.fillStyle = stale ? COLOR.label : COLOR.value;
      c.font = "600 40px ui-monospace, monospace";
      c.fillText(row.value, W - 34 - unitWidth, y + 4);
      if (row.unit) {
        c.fillStyle = COLOR.unit;
        c.font = "26px system-ui, sans-serif";
        c.fillText(row.unit, W - 34, y + 4);
      }
      c.textAlign = "left";
      y += 62;
    }

    if (p.note) {
      c.fillStyle = COLOR.note;
      c.font = "24px system-ui, sans-serif";
      wrap(c, p.note, 34, Math.min(y + 14, H - 108), W - 68, 30, 2);
    }

    // 下の行：レート、遅れ、古さ
    c.strokeStyle = COLOR.edge;
    line(c, 30, H - 74, W - 30, H - 74);
    c.fillStyle = stale ? COLOR.error : COLOR.foot;
    c.font = "24px system-ui, sans-serif";
    c.fillText(foot(p), 34, H - 34);
  }
}

function foot(p) {
  const parts = [];
  parts.push(p.hz == null ? "— Hz" : `${p.hz < 10 ? p.hz.toFixed(1) : Math.round(p.hz)} Hz`);
  if (p.lag != null) parts.push(`遅れ ${Math.round(p.lag * 1000)} ms`);
  if (p.state === "stale") parts.push(`${p.age.toFixed(0)} 秒前から来ていない`);
  return parts.join("  ·  ");
}

function roundRect(c, x, y, w, h, r) {
  c.beginPath();
  c.moveTo(x + r, y);
  c.arcTo(x + w, y, x + w, y + h, r);
  c.arcTo(x + w, y + h, x, y + h, r);
  c.arcTo(x, y + h, x, y, r);
  c.arcTo(x, y, x + w, y, r);
  c.closePath();
}

function line(c, x1, y1, x2, y2) {
  c.beginPath();
  c.moveTo(x1, y1);
  c.lineTo(x2, y2);
  c.stroke();
}

function measure(c, text, font) {
  const saved = c.font;
  c.font = font;
  const w = c.measureText(text).width;
  c.font = saved;
  return w;
}

function wrap(c, text, x, y, maxWidth, lineHeight, maxLines) {
  let lineText = "";
  let lines = 0;
  for (const ch of text) {
    if (c.measureText(lineText + ch).width > maxWidth) {
      c.fillText(lineText, x, y + lines * lineHeight);
      if (++lines >= maxLines) return;
      lineText = "";
    }
    lineText += ch;
  }
  c.fillText(lineText, x, y + lines * lineHeight);
}
