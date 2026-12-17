// スマホのセンサの値を、VR空間の数値パネルに並べる。
// データは /events（Server-Sent Events）から来る。server.pyを見ること。

import * as mat4 from "./mat4.js";
import { Panel } from "./panel.js";

const PANEL_W = 0.52;        // パネルの大きさ（メートル）
const PANEL_H = 0.65;
const RADIUS = 1.7;          // 目からの距離
const COLUMN_RAD = 0.33;     // 隣のパネルとの角度
const ROW_H = 0.72;          // 段の高さ
const EYE_HEIGHT = 1.5;      // VRでない画面での目の高さ

const canvas = document.getElementById("view");
const enterButton = document.getElementById("enter");
const statusText = document.getElementById("status");

const gl = canvas.getContext("webgl2", { xrCompatible: true, antialias: true, alpha: false });
if (!gl) {
  statusText.textContent = "WebGL2が使えません";
  throw new Error("no webgl2");
}

// ---- シェーダ ----

const program = buildProgram(`#version 300 es
in vec2 a_pos;
out vec2 v_uv;
uniform mat4 u_mvp;
void main() {
  v_uv = a_pos + 0.5;
  gl_Position = u_mvp * vec4(a_pos, 0.0, 1.0);
}`, `#version 300 es
precision mediump float;
in vec2 v_uv;
out vec4 color;
uniform sampler2D u_tex;
void main() {
  color = texture(u_tex, v_uv);
  if (color.a < 0.01) discard;
}`);
const uMvp = gl.getUniformLocation(program, "u_mvp");
const uTex = gl.getUniformLocation(program, "u_tex");

const quad = gl.createVertexArray();
gl.bindVertexArray(quad);
const buffer = gl.createBuffer();
gl.bindBuffer(gl.ARRAY_BUFFER, buffer);
// 原点を中心にした1x1の板。モデル行列で大きさと位置を決める
gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([
  -0.5, -0.5, 0.5, -0.5, -0.5, 0.5,
  -0.5, 0.5, 0.5, -0.5, 0.5, 0.5,
]), gl.STATIC_DRAW);
const aPos = gl.getAttribLocation(program, "a_pos");
gl.enableVertexAttribArray(aPos);
gl.vertexAttribPointer(aPos, 2, gl.FLOAT, false, 0, 0);
gl.bindVertexArray(null);

gl.enable(gl.DEPTH_TEST);
gl.enable(gl.BLEND);
gl.blendFunc(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA);
gl.clearColor(0.05, 0.06, 0.07, 1);

function buildProgram(vertexSource, fragmentSource) {
  const compile = (type, source) => {
    const shader = gl.createShader(type);
    gl.shaderSource(shader, source);
    gl.compileShader(shader);
    if (!gl.getShaderParameter(shader, gl.COMPILE_STATUS)) {
      throw new Error(gl.getShaderInfoLog(shader));
    }
    return shader;
  };
  const p = gl.createProgram();
  gl.attachShader(p, compile(gl.VERTEX_SHADER, vertexSource));
  gl.attachShader(p, compile(gl.FRAGMENT_SHADER, fragmentSource));
  gl.linkProgram(p);
  if (!gl.getProgramParameter(p, gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(p));
  return p;
}

// ---- 並べ方 ----

const panels = [];   // { panel, model }
let snapshot = null;

/** パネルを、目の前の円筒に沿って並べる。多いときは上下2段。 */
function layout(items) {
  while (panels.length < items.length) panels.push({ panel: new Panel(gl), model: mat4.identity() });

  const rows = items.length > 5 ? 2 : 1;
  const perRow = Math.ceil(items.length / rows);
  items.forEach((data, i) => {
    const row = Math.floor(i / perRow);
    const column = i % perRow;
    const inRow = Math.min(perRow, items.length - row * perRow);
    const angle = (column - (inRow - 1) / 2) * COLUMN_RAD;
    // 上の段は少し高く、下の段は少し低く。どちらも目の高さを中心にする
    const y = EYE_HEIGHT + (rows === 1 ? 0 : (rows - 1) / 2 * ROW_H - row * ROW_H);

    const place = mat4.multiply(
      mat4.rotationY(angle),
      mat4.translation(0, 0, -RADIUS));
    const model = mat4.multiply(
      mat4.translation(0, y, 0),
      mat4.multiply(place, mat4.scaling(PANEL_W, PANEL_H, 1)));
    panels[i].model = model;
    panels[i].panel.update(data);
  });
  panels.length = Math.max(panels.length, items.length);
  return items.length;
}

function visiblePanels() {
  if (!snapshot || !snapshot.devices.length) return [];
  // 今は1台目だけを出す。複数台は、台ごとに段を分ける余地を残す
  return snapshot.devices[0].panels;
}

// ---- 描く ----

function drawScene(projection, view, count) {
  gl.useProgram(program);
  gl.bindVertexArray(quad);
  gl.uniform1i(uTex, 0);
  gl.activeTexture(gl.TEXTURE0);
  const viewProjection = mat4.multiply(projection, view);
  for (let i = 0; i < count; i++) {
    gl.bindTexture(gl.TEXTURE_2D, panels[i].panel.texture);
    gl.uniformMatrix4fv(uMvp, false, mat4.multiply(viewProjection, panels[i].model));
    gl.drawArrays(gl.TRIANGLES, 0, 6);
  }
  gl.bindVertexArray(null);
}

// ---- VRでない画面 ----

let xrSession = null;

function renderFlat() {
  if (xrSession) return;
  const dpr = Math.min(devicePixelRatio, 2);
  const width = Math.floor(canvas.clientWidth * dpr);
  const height = Math.floor(canvas.clientHeight * dpr);
  if (canvas.width !== width || canvas.height !== height) {
    canvas.width = width;
    canvas.height = height;
  }
  const count = layout(visiblePanels());
  gl.bindFramebuffer(gl.FRAMEBUFFER, null);
  gl.viewport(0, 0, canvas.width, canvas.height);
  gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT);
  // 画面では全部が入るように、少し引いて見る
  const projection = mat4.perspective(Math.PI / 3, canvas.width / canvas.height, 0.1, 100);
  const view = mat4.multiply(mat4.lookAtOrigin(EYE_HEIGHT, 0), mat4.translation(0, 0, -0.6));
  drawScene(projection, view, count);
  requestAnimationFrame(renderFlat);
}

// ---- VR ----

function onXRFrame(time, frame) {
  const session = frame.session;
  session.requestAnimationFrame(onXRFrame);
  const pose = frame.getViewerPose(xrRefSpace);
  if (!pose) return;

  const count = layout(visiblePanels());
  const layer = session.renderState.baseLayer;
  gl.bindFramebuffer(gl.FRAMEBUFFER, layer.framebuffer);
  gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT);
  for (const view of pose.views) {
    const vp = layer.getViewport(view);
    gl.viewport(vp.x, vp.y, vp.width, vp.height);
    drawScene(view.projectionMatrix, view.transform.inverse.matrix, count);
  }
}

let xrRefSpace = null;

async function enterVR() {
  try {
    xrSession = await navigator.xr.requestSession("immersive-vr", {
      optionalFeatures: ["local-floor"],
    });
  } catch (e) {
    setStatus(`VRに入れませんでした: ${e.message}`, true);
    return;
  }
  enterButton.textContent = "VRを出る";
  await gl.makeXRCompatible();
  xrSession.updateRenderState({ baseLayer: new XRWebGLLayer(xrSession, gl) });
  try {
    xrRefSpace = await xrSession.requestReferenceSpace("local-floor");
  } catch {
    // local-floorが無いヘッドセットでは、床の高さが分からない
    xrRefSpace = await xrSession.requestReferenceSpace("local");
  }
  xrSession.addEventListener("end", () => {
    xrSession = null;
    enterButton.textContent = "VRで見る";
    requestAnimationFrame(renderFlat);
  });
  xrSession.requestAnimationFrame(onXRFrame);
}

enterButton.addEventListener("click", () => {
  if (xrSession) xrSession.end();
  else enterVR();
});

// ---- データ ----

function setStatus(text, bad = false) {
  statusText.innerHTML = text;
  statusText.classList.toggle("bad", bad);
}

function describe() {
  if (!snapshot) return;
  const device = snapshot.devices[0];
  if (!device) {
    setStatus("スマホからのデータがまだ来ていません。アプリで［開始］を押してください", true);
    return;
  }
  const stale = device.panels.filter((p) => p.state === "stale").length;
  setStatus(`<b>${device.name}</b> ・ ${device.panels.length}枚`
    + (stale ? ` ・ <span class="bad">${stale}枚が停止</span>` : "")
    + ` ・ 受信 ${snapshot.received.toLocaleString()}件`);
}

function connect() {
  const source = new EventSource("/events");
  source.onmessage = (e) => {
    snapshot = JSON.parse(e.data);
    describe();
  };
  source.onerror = () => {
    setStatus("サーバとの接続が切れました。つなぎ直しています…", true);
    source.close();
    setTimeout(connect, 1000);
  };
}

// ---- 起動 ----

if (navigator.xr) {
  navigator.xr.isSessionSupported("immersive-vr").then((ok) => {
    enterButton.disabled = !ok;
    if (!ok) setStatus("このブラウザではVRに入れません（画面では見られます）");
  });
} else if (!window.isSecureContext) {
  setStatus("HTTPSかlocalhostで開かないと、WebXRが使えません", true);
} else {
  setStatus("このブラウザはWebXRに対応していません（画面では見られます）");
}

connect();
requestAnimationFrame(renderFlat);
