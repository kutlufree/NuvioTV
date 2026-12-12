//! Ana ekran: düzen, animasyon ve çizim (OpenGL ES 2, harici crate yok).
use std::ffi::{c_void, CString};
use std::sync::Mutex;
#[cfg_attr(target_os = "android", link(name = "GLESv2"))]
extern "C" {
    fn glCreateProgram() -> u32; fn glCreateShader(t: u32) -> u32;
    fn glShaderSource(s: u32, n: i32, p: *const *const u8, l: *const i32);
    fn glCompileShader(s: u32); fn glAttachShader(p: u32, s: u32);
    fn glBindAttribLocation(p: u32, i: u32, n: *const u8);
    fn glLinkProgram(p: u32); fn glUseProgram(p: u32);
    fn glGetUniformLocation(p: u32, n: *const u8) -> i32;
    fn glUniform1f(l: i32, a: f32); fn glUniform2f(l: i32, a: f32, b: f32);
    fn glUniform4f(l: i32, a: f32, b: f32, c: f32, d: f32);
    fn glVertexAttribPointer(i: u32, s: i32, t: u32, n: u8, st: i32, p: *const f32);
    fn glEnableVertexAttribArray(i: u32); fn glDrawArrays(m: u32, f: i32, c: i32);
    fn glBindTexture(t: u32, id: u32); fn glViewport(x: i32, y: i32, w: i32, h: i32);
    fn glClearColor(r: f32, g: f32, b: f32, a: f32); fn glClear(m: u32);
    fn glEnable(c: u32); fn glBlendFunc(s: u32, d: u32); fn glBindBuffer(t: u32, b: u32);
}
#[derive(Clone, Copy, Default)]
struct Card { poster: u32, wide: u32, info: u32 }
#[derive(Default)]
struct Row { title: u32, cards: Vec<Card>, col: usize, pos: f32, vel: f32, focus: f32, hero: bool }
struct State { rows: Vec<Row>, row: usize, y: f32, w: f32, h: f32, prog: u32, loc: [i32; 5], top: bool, tab: usize, tx: f32, tabs: [u32; 4], menu: usize, sel: usize, mt: [u32; 3], ma: f32 }
static S: Mutex<State> = Mutex::new(State { rows: Vec::new(), row: 0, y: 0.0, w: 1920.0, h: 1080.0, prog: 0, loc: [0; 5], top: false, tab: 1, tx: 1.0, tabs: [0; 4], menu: 0, sel: 0, mt: [0; 3], ma: 0.0 });

const VS: &str = "attribute vec2 p;uniform mediump vec4 r;uniform vec2 s;varying vec2 u;void main(){u=p;vec2 q=(r.xy+p*r.zw)/s*2.0-1.0;gl_Position=vec4(q.x,-q.y,0.0,1.0);}";
const FS: &str = "precision mediump float;varying vec2 u;uniform sampler2D t;uniform mediump vec4 r;uniform vec4 c;uniform float m;\
void main(){float R=14.0;vec2 d=abs((u-0.5)*r.zw)-r.zw*0.5+R;float e=length(max(d,0.0))-R;\
float a=1.0-smoothstep(-1.0,1.0,e);vec4 o=m>0.5?texture2D(t,u)*c.a:vec4(c.rgb*c.a,c.a);\
if(m>1.5){o=vec4(c.a)*smoothstep(-5.0,-3.0,e);}gl_FragColor=o*a;}";

unsafe fn shader(kind: u32, src: &str) -> u32 {
    let s = glCreateShader(kind);
    let c = CString::new(src).unwrap();
    let p = c.as_ptr() as *const u8;
    glShaderSource(s, 1, &p, std::ptr::null());
    glCompileShader(s);
    s
}
/// mode: 0 düz renk, 1 doku, 2 çerçeve
unsafe fn quad(s: &State, x: f32, y: f32, w: f32, h: f32, tex: u32, mode: f32, a: f32) {
    if x > s.w || x + w < 0.0 || y > s.h || y + h < 0.0 { return; }
    glBindTexture(0x0DE1, tex);
    glUniform4f(s.loc[0], x, y, w, h);
    let g = if mode < 0.5 { 0.14 } else { 1.0 };
    glUniform4f(s.loc[2], g, g, g, a);
    glUniform1f(s.loc[3], mode);
    glDrawArrays(5, 0, 4);
}
/// Kritik sönümlü yay: hızlanır, yumuşak durur, sekme yapmaz.
fn spring(p: &mut f32, v: &mut f32, to: f32, dt: f32) {
    let k: f32 = 260.0;
    *v += (k * (to - *p) - 2.0 * k.sqrt() * *v) * dt;
    *p += *v * dt;
}
fn height(r: &Row, k: f32) -> f32 { if r.hero { 640.0 * k } else { 600.0 * k } }
fn ease(v: &mut f32, to: f32, dt: f32) { *v += (to - *v) * (1.0 - (-14.0 * dt).exp()); }

macro_rules! jni { ($n:ident($($a:ident: $t:ty),*) $(-> $r:ty)? $b:block) => {
    #[no_mangle] pub extern "system" fn $n(_e: *mut c_void, _c: *mut c_void, $($a: $t),*) $(-> $r)? $b
}}
jni!(Java_com_nuvio_tv_ui_rust_Native_init() { unsafe {
    let mut s = S.lock().unwrap();
    let p = glCreateProgram();
    glAttachShader(p, shader(0x8B31, VS)); glAttachShader(p, shader(0x8B30, FS));
    glBindAttribLocation(p, 0, b"p\0".as_ptr()); glLinkProgram(p);
    s.prog = p;
    for (i, n) in [&b"r\0"[..], b"s\0", b"c\0", b"m\0"].iter().enumerate() { s.loc[i] = glGetUniformLocation(p, n.as_ptr()); }
    // GL bağlamı yenilendiyse eski doku numaraları geçersizdir
    for r in s.rows.iter_mut() { r.title = 0; for c in r.cards.iter_mut() { c.poster = 0; c.wide = 0; c.info = 0; } }
}});
jni!(Java_com_nuvio_tv_ui_rust_Native_resize(w: i32, h: i32) { unsafe {
    let mut s = S.lock().unwrap(); s.w = w as f32; s.h = h as f32; glViewport(0, 0, w, h);
}});
jni!(Java_com_nuvio_tv_ui_rust_Native_row(row: i32, count: i32) {
    let mut s = S.lock().unwrap();
    let i = row as usize;
    if i == 0 { s.rows.truncate(0); s.row = 0; s.y = 0.0; }
    s.rows.push(Row { cards: vec![Card::default(); count.unsigned_abs() as usize], hero: count < 0, ..Default::default() });
});
jni!(Java_com_nuvio_tv_ui_rust_Native_tex(row: i32, col: i32, kind: i32, id: i32) {
    let mut s = S.lock().unwrap();
    let Some(r) = s.rows.get_mut(row as usize) else { return };
    if kind == 4 { s.tabs[col as usize] = id as u32; return; }
    if kind == 5 { s.mt[col as usize] = id as u32; return; }
    let Some(r) = s.rows.get_mut(row as usize) else { return };
    if kind == 3 { r.title = id as u32; return; }
    let Some(c) = r.cards.get_mut(col as usize) else { return };
    match kind { 0 => c.poster = id as u32, 1 => c.wide = id as u32, _ => c.info = id as u32 }
});
/// 0 yukarı, 1 aşağı, 2 sol, 3 sağ. Kenarda -1 döner (tuş uygulamaya bırakılır).
jni!(Java_com_nuvio_tv_ui_rust_Native_key(dir: i32) -> i32 {
    let mut s = S.lock().unwrap();
    let n = s.rows.len();
    if n == 0 { return -1; }
    if s.menu > 0 {
        if dir == 0 && s.sel > 0 { s.sel -= 1; }
        if dir == 1 && s.sel + 1 < s.menu { s.sel += 1; }
        return 1_000_000 + s.sel as i32;
    }
    if s.top {
        match dir {
            1 => { s.top = false; return (s.row * 1000 + s.rows[s.row].col) as i32; }
            2 => { if s.tab == 0 { return -1; } s.tab -= 1; }
            3 => { if s.tab < 3 { s.tab += 1; } }
            _ => {}
        }
        return -100 - s.tab as i32;
    }
    if dir == 0 && s.row == 0 { s.top = true; s.tab = 1; return -101; }
    let mut row = s.row;
    match dir {
        0 => { if row == 0 { return -1; } row -= 1; }
        1 => { if row + 1 >= n { return -1; } row += 1; }
        _ => {
            let r = &mut s.rows[row];
            if dir == 2 { if r.col == 0 { return -1; } r.col -= 1; }
            else if dir == 3 { if r.col + 1 >= r.cards.len() { return -1; } r.col += 1; }
        }
    }
    s.row = row;
    (row * 1000 + s.rows[row].col) as i32
});
jni!(Java_com_nuvio_tv_ui_rust_Native_frame(dt: f32) { unsafe {
    let mut g = S.lock().unwrap();
    let s = &mut *g;
    let k = s.h / 1080.0;
    let (cw, ch, ww, gap, _step) = (250.0 * k, 375.0 * k, 667.0 * k, 20.0 * k, 650.0 * k);
    glClearColor(0.035, 0.035, 0.05, 1.0); glClear(0x4000);
    glUseProgram(s.prog); glBindBuffer(0x8892, 0); glEnable(0x0BE2); glBlendFunc(1, 0x0303);
    static V: [f32; 8] = [0.0, 0.0, 1.0, 0.0, 0.0, 1.0, 1.0, 1.0];
    glVertexAttribPointer(0, 2, 0x1406, 0, 0, V.as_ptr()); glEnableVertexAttribArray(0);
    glUniform2f(s.loc[1], s.w, s.h);
    let target: f32 = s.rows.iter().take(s.row).map(|r| height(r, k)).sum();
    ease(&mut s.y, target, dt);
    let mut top = 130.0 * k - s.y;
    for i in 0..s.rows.len() {
        let active = i == s.row && !s.top;
        let r = &mut s.rows[i];
        let col = r.col as f32;
        spring(&mut r.pos, &mut r.vel, col, dt);
        ease(&mut r.focus, if active { 1.0 } else { 0.0 }, dt);
        let y0 = top;
        top += height(r, k);
        let r = &s.rows[i];
        if y0 > s.h || top < 0.0 || i + 1 < s.row { continue; }
        let x0 = 80.0 * k;
        if r.hero {
            let (hw, hh) = (s.w - 160.0 * k, 540.0 * k);
            quad(s, x0, y0, hw, hh, 0, 0.0, 1.0);
            let base = r.pos.floor().max(0.0) as usize;
            let frac = (r.pos - base as f32).clamp(0.0, 1.0);
            for (j, a) in [(base, 1.0), (base + 1, frac)] {
                if let Some(c) = r.cards.get(j) { if c.wide != 0 { quad(s, x0, y0, hw, hh, c.wide, 1.0, a); } }
            }
            if let Some(c) = r.cards.get(r.col) {
                if c.info != 0 {
                    quad(s, x0 + 24.0 * k, y0 + hh - 200.0 * k, 1040.0 * k, 180.0 * k, 0, 0.0, 0.7);
                    quad(s, x0 + 44.0 * k, y0 + hh - 190.0 * k, 1000.0 * k, 160.0 * k, c.info, 1.0, 1.0);
                }
            }
            for j in 0..r.cards.len() {
                quad(s, x0 + hw / 2.0 + (j as f32 - r.cards.len() as f32 / 2.0) * 34.0 * k, y0 + hh + 18.0 * k,
                    22.0 * k, 8.0 * k, 0, 0.0, if j == r.col { 1.0 } else { 0.35 });
            }
            if active { quad(s, x0, y0, hw, hh, 0, 2.0, r.focus); }
            continue;
        }
        if r.title != 0 { quad(s, x0, y0, 800.0 * k, 50.0 * k, r.title, 1.0, 1.0); }
        let y = y0 + 65.0 * k;
        for (j, c) in r.cards.iter().enumerate() {
            let d = j as f32 - r.pos;
            let g = (1.0 - d.abs()).max(0.0) * r.focus;
            let x = x0 + d * (cw + gap) + (ww - cw) * d.clamp(0.0, 1.0) * r.focus;
            let w = cw + (ww - cw) * g;
            quad(s, x, y, w, ch, 0, 0.0, 1.0);
            if c.poster != 0 { quad(s, x, y, w, ch, c.poster, 1.0, 1.0); }
            if c.wide != 0 && g > 0.01 { quad(s, x, y, w, ch, c.wide, 1.0, g); }
            if c.info != 0 && j == r.col && g > 0.01 { quad(s, x0, y + ch + 15.0 * k, 1000.0 * k, 160.0 * k, c.info, 1.0, g * g); }
        }
        if r.focus > 0.01 { quad(s, x0, y, cw + (ww - cw) * r.focus, ch, 0, 2.0, r.focus); }
    }
    // üst hap menü: seçim kutusu sekmeler arasında kayar
    let (tw, th) = (220.0 * k, 60.0 * k);
    let left = s.w - 4.0 * tw - 60.0 * k;
    ease(&mut s.tx, s.tab as f32, dt);
    quad(s, left, 30.0 * k, 4.0 * tw, th, 0, 0.0, 0.95);
    let hx = left + s.tx * tw;
    quad(s, hx, 30.0 * k, tw, th, 0, 0.0, 1.0);
    if s.top { quad(s, hx, 30.0 * k, tw, th, 0, 2.0, 1.0); }
    for i in 0..4 { if s.tabs[i] != 0 { quad(s, left + i as f32 * tw, 30.0 * k, tw, th, s.tabs[i], 1.0, 1.0); } }
    // uzun basma menüsü
    let open = if s.menu > 0 { 1.0 } else { 0.0 };
    ease(&mut s.ma, open, dt);
    if s.ma > 0.01 {
        let x = s.w - 560.0 * k * s.ma;
        quad(s, x, 0.0, 600.0 * k, s.h, 0, 0.0, s.ma);
        for i in 0..s.menu {
            let y = 380.0 * k + i as f32 * 100.0 * k;
            if i == s.sel { quad(s, x + 40.0 * k, y, 480.0 * k, 80.0 * k, 0, 2.0, 1.0); }
            quad(s, x + 40.0 * k, y, 480.0 * k, 80.0 * k, s.mt[i], 1.0, s.ma);
        }
    }
}});
jni!(Java_com_nuvio_tv_ui_rust_Native_menu(count: i32) {
    let mut s = S.lock().unwrap(); s.menu = (count as usize).min(3); s.sel = 0;
});
