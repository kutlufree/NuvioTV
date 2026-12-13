//! OpenGL ES 2.0 Rust UI motoru (thread-local GL shader, dusuk bellek / 60fps).
use std::cell::RefCell;
use std::ffi::{c_void, CString};
use std::sync::Mutex;

#[cfg_attr(target_os = "android", link(name = "GLESv2"))]
extern "C" {
    fn glCreateProgram() -> u32;
    fn glCreateShader(t: u32) -> u32;
    fn glShaderSource(s: u32, n: i32, p: *const *const u8, l: *const i32);
    fn glCompileShader(s: u32);
    fn glAttachShader(p: u32, s: u32);
    fn glBindAttribLocation(p: u32, i: u32, n: *const u8);
    fn glLinkProgram(p: u32);
    fn glUseProgram(p: u32);
    fn glGetUniformLocation(p: u32, n: *const u8) -> i32;
    fn glUniform1f(l: i32, a: f32);
    fn glUniform2f(l: i32, a: f32, b: f32);
    fn glUniform4f(l: i32, a: f32, b: f32, c: f32, d: f32);
    fn glVertexAttribPointer(i: u32, s: i32, t: u32, n: u8, st: i32, p: *const f32);
    fn glEnableVertexAttribArray(i: u32);
    fn glDrawArrays(m: u32, f: i32, c: i32);
    fn glBindTexture(t: u32, id: u32);
    fn glViewport(x: i32, y: i32, w: i32, h: i32);
    fn glClearColor(r: f32, g: f32, b: f32, a: f32);
    fn glClear(m: u32);
    fn glEnable(c: u32);
    fn glBlendFunc(s: u32, d: u32);
    fn glBindBuffer(t: u32, b: u32);
}

thread_local! {
    static GL: RefCell<(u32, [i32; 5])> = RefCell::new((0, [0; 5]));
}

#[derive(Clone, Copy, Default)]
struct Card { poster: u32, wide: u32, info: u32, prog: f32 }

#[derive(Default)]
struct Row { chips: bool, title: u32, cards: Vec<Card>, col: usize, pos: f32, vel: f32, focus: f32, hero: bool }

struct State {
    rows: Vec<Row>, row: usize, y: f32, w: f32, h: f32,
    top: bool, tab: usize, ftab: usize, tx: f32,
    tabs: [u32; 8], tcx: [f32; 8], tcw: [f32; 8],
    p1x: f32, p1w: f32, p2x: f32, p2w: f32, detw: f32,
    menu: usize, sel: usize, mt: [u32; 3], bar: f32, ma: f32,
    page: bool, pn: usize, ps: usize, px: f32, py: f32, pl_py: f32, pl_my: f32, pt: [u32; 48],
    ep_sc: usize, ep_ss: usize,
    st_area: usize, chip_cnt: usize, chip_foc: usize, chip_act: usize,
    cx_chip: [f32; 10], cw_chip: [f32; 10], cs_chip: [i32; 10],
    pl_flags: i32, pl_dcnt: usize, pl_dsel: usize, pl_mcnt: usize, pl_msel: usize, pl_up: bool, pl_dim: f32,
}

static S: Mutex<State> = Mutex::new(State {
    rows: Vec::new(), row: 0, y: 0.0, w: 1920.0, h: 1080.0,
    top: false, tab: 2, ftab: 2, tx: 2.0,
    tabs: [0; 8],
    tcx: [106.0, 1140.0, 1245.0, 1354.0, 1479.0, 1614.0, 1754.0, 1816.0],
    tcw: [72.0, 68.0, 96.0, 112.0, 132.0, 140.0, 56.0, 56.0],
    p1x: 1095.0, p1w: 592.0, p2x: 1718.0, p2w: 134.0, detw: 274.0,
    menu: 0, sel: 0, mt: [0; 3], bar: 0.0, ma: 0.0,
    page: false, pn: 0, ps: 0, px: 0.0, py: 0.0, pl_py: 0.0, pl_my: 0.0, pt: [0; 48],
    ep_sc: 0, ep_ss: 0,
    st_area: 1, chip_cnt: 0, chip_foc: 0, chip_act: 1,
    cx_chip: [0.0; 10], cw_chip: [0.0; 10], cs_chip: [0; 10],
    pl_flags: 0, pl_dcnt: 0, pl_dsel: 0, pl_mcnt: 0, pl_msel: 0, pl_up: false, pl_dim: 1.0,
});

const VS: &str = "attribute vec2 p;uniform mediump vec4 r;uniform vec2 s;varying vec2 u;\
void main(){u=p;vec2 q=(r.xy+p*r.zw)/s*2.0-1.0;gl_Position=vec4(q.x,-q.y,0.0,1.0);}";

const FS: &str = "precision mediump float;varying vec2 u;uniform sampler2D t;\
uniform mediump vec4 r;uniform vec4 c;uniform float m;uniform float rad;\
void main(){\
if(m>7.5){\
vec2 p1=(u-vec2(0.56,0.14))*vec2(0.75,1.10);\
float g=max(0.0,1.0-dot(p1,p1)*0.85);\
vec3 bg=mix(vec3(0.020,0.028,0.068),vec3(0.068,0.115,0.295),g*0.92);\
gl_FragColor=vec4(bg,1.0);return;\
}\
float a=1.0;\
float e=-10.0;\
if(m>1.5&&m<3.5){\
float R=clamp(rad,0.0,min(r.z,r.w)*0.5);\
vec2 d=abs((u-0.5)*r.zw)-r.zw*0.5+R;\
e=length(max(d,0.0))+min(max(d.x,d.y),0.0)-R;\
a=1.0-smoothstep(-1.0,1.0,e);\
}else if(rad>0.5){\
vec2 d=abs((u-0.5)*r.zw)-r.zw*0.5+rad;\
if(d.x>0.0&&d.y>0.0)a=clamp(rad+0.5-length(d),0.0,1.0);\
}\
if(m>1.5&&m<3.5){\
float bw=(m<2.5)?3.5:1.5;\
float inner=smoothstep(-bw-1.0,-bw+1.0,e);\
float ba=a*inner*c.a;\
gl_FragColor=vec4(c.rgb*ba,ba);return;\
}\
if(m>4.5&&m<5.5){\
float sx=1.0-smoothstep(0.05,0.72,u.x);\
float sy=smoothstep(0.38,1.0,u.y);\
float sa=clamp(sx*0.86+sy*0.72,0.0,0.94)*c.a*a;\
gl_FragColor=vec4(c.rgb*sa,sa);return;\
}\
if(m>3.5&&m<4.5){\
float ta=texture2D(t,u).a*c.a*a;\
gl_FragColor=vec4(c.rgb*ta,ta);return;\
}\
vec4 o=(m>0.5)?texture2D(t,u)*c.a:vec4(c.rgb*c.a,c.a);\
gl_FragColor=o*a;\
}";

unsafe fn shader(kind: u32, src: &str) -> u32 {
    let s = glCreateShader(kind);
    let c = CString::new(src).unwrap();
    let p = c.as_ptr() as *const u8;
    glShaderSource(s, 1, &p, std::ptr::null());
    glCompileShader(s);
    s
}

unsafe fn quadc(s: &State, loc: &[i32; 5], x: f32, y: f32, w: f32, h: f32, tex: u32, mode: f32, r: f32, g: f32, b: f32, a: f32, rad: f32) {
    if w <= 0.0 || h <= 0.0 || x > s.w || x + w < 0.0 || y > s.h || y + h < 0.0 { return; }
    glBindTexture(0x0DE1, tex);
    glUniform4f(loc[0], x, y, w, h);
    glUniform4f(loc[2], r, g, b, a);
    glUniform1f(loc[3], mode);
    glUniform1f(loc[4], rad);
    glDrawArrays(5, 0, 4);
}

fn spring(p: &mut f32, v: &mut f32, to: f32, dt: f32) -> bool {
    if (to - *p).abs() < 0.005 && v.abs() < 0.02 {
        *p = to; *v = 0.0; return false;
    }
    let k: f32 = 360.0;
    *v += (k * (to - *p) - 2.0 * k.sqrt() * *v) * dt;
    *p += *v * dt;
    true
}

fn height(r: &Row, k: f32) -> f32 {
    if r.hero { 822.0 * k } else if r.chips { 172.0 * k } else { 760.0 * k }
}

fn ease(v: &mut f32, to: f32, dt: f32) -> bool {
    if (to - *v).abs() < 0.002 { *v = to; return false; }
    *v += (to - *v) * (1.0 - (-24.0 * dt).exp());
    true
}

macro_rules! jni {
    ($n:ident($($a:ident: $t:ty),*) $(-> $r:ty)? $b:block) => {
        #[no_mangle] pub extern "system" fn $n(_e: *mut c_void, _c: *mut c_void, $($a: $t),*) $(-> $r)? $b
    }
}

jni!(Java_com_nuvio_tv_ui_rust_Native_init() { unsafe {
    let p = glCreateProgram();
    glAttachShader(p, shader(0x8B31, VS));
    glAttachShader(p, shader(0x8B30, FS));
    glBindAttribLocation(p, 0, b"p\0".as_ptr());
    glLinkProgram(p);
    let mut loc = [0; 5];
    for (i, n) in [&b"r\0"[..], b"s\0", b"c\0", b"m\0", b"rad\0"].iter().enumerate() {
        loc[i] = glGetUniformLocation(p, n.as_ptr());
    }
    GL.with(|g| *g.borrow_mut() = (p, loc));
}});

jni!(Java_com_nuvio_tv_ui_rust_Native_resize(w: i32, h: i32) { unsafe {
    let mut s = S.lock().unwrap();
    s.w = w as f32; s.h = h as f32;
    glViewport(0, 0, w, h);
}});

jni!(Java_com_nuvio_tv_ui_rust_Native_tabSlot(index: i32, cx: f32, cw: f32) {
    let mut s = S.lock().unwrap();
    if let Some(slot) = s.tcx.get_mut(index as usize) { *slot = cx; }
    if let Some(slot) = s.tcw.get_mut(index as usize) { *slot = cw; }
});

jni!(Java_com_nuvio_tv_ui_rust_Native_tabBars(p1x: f32, p1w: f32, p2x: f32, p2w: f32, detw: f32) {
    let mut s = S.lock().unwrap();
    s.p1x = p1x; s.p1w = p1w; s.p2x = p2x; s.p2w = p2w; s.detw = detw;
});

jni!(Java_com_nuvio_tv_ui_rust_Native_filterTab(tab: i32) {
    let mut s = S.lock().unwrap();
    let t = (tab as usize).clamp(2, 4);
    s.ftab = t;
    if !s.top { s.tab = t; s.tx = t as f32; }
});

jni!(Java_com_nuvio_tv_ui_rust_Native_cardMeta(row: i32, col: i32, prog: f32, _badge: i32) {
    let mut s = S.lock().unwrap();
    if let Some(r) = s.rows.get_mut(row as usize) {
        if let Some(c) = r.cards.get_mut(col as usize) { c.prog = prog; }
    }
});

jni!(Java_com_nuvio_tv_ui_rust_Native_epMeta(sc: i32, ss: i32) {
    let mut s = S.lock().unwrap();
    s.ep_sc = sc.max(0) as usize;
    s.ep_ss = ss.max(0) as usize;
});

jni!(Java_com_nuvio_tv_ui_rust_Native_streamMeta(area: i32, cnt: i32, foc: i32, act: i32) {
    let mut s = S.lock().unwrap();
    s.st_area = area.max(0) as usize;
    s.chip_cnt = (cnt.max(0) as usize).min(10);
    s.chip_foc = foc.max(0) as usize;
    s.chip_act = act.max(0) as usize;
});

jni!(Java_com_nuvio_tv_ui_rust_Native_chipSlot(index: i32, x: f32, w: f32, status: i32) {
    let mut s = S.lock().unwrap();
    let i = index as usize;
    if i < 10 { s.cx_chip[i] = x; s.cw_chip[i] = w; s.cs_chip[i] = status; }
});

jni!(Java_com_nuvio_tv_ui_rust_Native_row(row: i32, count: i32) {
    let mut s = S.lock().unwrap();
    let i = row as usize;
    s.page = false;
    if i == 0 { s.rows.truncate(0); s.row = 0; s.y = 0.0; }
    s.rows.push(Row {
        cards: vec![Card::default(); (count.unsigned_abs() % 1000) as usize],
        hero: count < 0, chips: count >= 1000, ..Default::default()
    });
});

jni!(Java_com_nuvio_tv_ui_rust_Native_tex(row: i32, col: i32, kind: i32, id: i32) {
    let mut s = S.lock().unwrap();
    if kind == 4 { if let Some(t) = s.tabs.get_mut(col as usize) { *t = id as u32; } return; }
    if kind == 5 { if let Some(t) = s.mt.get_mut(col as usize) { *t = id as u32; } return; }
    let Some(r) = s.rows.get_mut(row as usize) else { return };
    if kind == 3 { r.title = id as u32; return; }
    let Some(c) = r.cards.get_mut(col as usize) else { return };
    match kind { 0 => c.poster = id as u32, 1 => c.wide = id as u32, _ => c.info = id as u32 }
});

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
            3 => { if s.tab < 7 { s.tab += 1; } }
            _ => {}
        }
        return -100 - s.tab as i32;
    }
    if dir == 0 && s.row == 0 { s.top = true; s.tab = s.ftab; return -100 - s.tab as i32; }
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

jni!(Java_com_nuvio_tv_ui_rust_Native_frame(dt: f32) -> i32 { unsafe {
    let mut anim = false;
    let (prog, loc) = GL.with(|g| *g.borrow());
    if prog == 0 { return 0; }
    let mut g = S.lock().unwrap();
    let s = &mut *g;
    let k = s.h / 1080.0;
    if s.page && s.pn >= 800 {
        glClearColor(0.0, 0.0, 0.0, 0.0);
    } else {
        glClearColor(0.0, 0.0, 0.0, 1.0);
    }
    glClear(0x4000);
    glUseProgram(prog);
    glBindBuffer(0x8892, 0);
    glEnable(0x0BE2);
    glBlendFunc(1, 0x0303);
    static V: [f32; 8] = [0.0, 0.0, 1.0, 0.0, 0.0, 1.0, 1.0, 1.0];
    glVertexAttribPointer(0, 2, 0x1406, 0, 0, V.as_ptr());
    glEnableVertexAttribArray(0);
    glUniform2f(loc[1], s.w, s.h);


    if s.page {
        if s.pn >= 900 {
            quadc(s, &loc, 0.0, 0.0, s.w, s.h, 0, 0.0, 0.01, 0.02, 0.06, 0.72, 0.0);
            if s.pt[0] != 0 { quadc(s, &loc, 220.0 * k, 130.0 * k, 1480.0 * k, 820.0 * k, s.pt[0], 1.0, 1.0, 1.0, 1.0, 1.0, 0.0); }
            return if anim { 1 } else { 0 };
        }
        if s.pn >= 800 {
            let f = s.pl_flags;
            let d = s.pl_dim;
            if (f & 1) != 0 {
                quadc(s, &loc, 0.0, 0.0, s.w, s.h, 0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0);
                if s.pt[0] != 0 { quadc(s, &loc, 0.0, 0.0, s.w, s.h, s.pt[0], 1.0, 1.0, 1.0, 1.0, 0.72, 0.0); }
                quadc(s, &loc, 0.0, 0.0, s.w, s.h, 0, 5.0, 0.0, 0.0, 0.0, 0.88, 0.0);
                if s.pt[1] != 0 { quadc(s, &loc, 360.0 * k, 220.0 * k, 1200.0 * k, 640.0 * k, s.pt[1], 1.0, 1.0, 1.0, 1.0, 1.0, 0.0); }
                return 0;
            }
            if (f & 2) != 0 {
                quadc(s, &loc, 0.0, 0.0, s.w, s.h, 0, 0.0, 0.02, 0.03, 0.08, 0.82, 0.0);
                if s.pt[10] != 0 { quadc(s, &loc, 70.0 * k, 36.0 * k, 1780.0 * k, 1000.0 * k, s.pt[10], 1.0, d, d, d, 1.0, 0.0); }
                if s.pt[11] != 0 { quadc(s, &loc, 1410.0 * k, 948.0 * k, 430.0 * k, 80.0 * k, s.pt[11], 1.0, d, d, d, 1.0, 0.0); }
            }
            if (f & 128) != 0 {
                if s.pt[2] != 0 { quadc(s, &loc, 48.0 * k, 32.0 * k, 660.0 * k, 520.0 * k, s.pt[2], 1.0, d, d, d, 1.0, 0.0); }
                if s.pt[3] != 0 { quadc(s, &loc, 1340.0 * k, 32.0 * k, 532.0 * k, 260.0 * k, s.pt[3], 1.0, d, d, d, 1.0, 0.0); }
            }
            if (f & 64) != 0 && s.pt[9] != 0 {
                quadc(s, &loc, 380.0 * k, 36.0 * k, 1160.0 * k, 260.0 * k, s.pt[9], 1.0, d, d, d, 1.0, 0.0);
            }
            if (f & 256) != 0 && s.pt[23] != 0 {
                quadc(s, &loc, 640.0 * k, 400.0 * k, 640.0 * k, 280.0 * k, s.pt[23], 1.0, d, d, d, 1.0, 0.0);
            }
            if (f & 4) != 0 {
                quadc(s, &loc, 0.0, 0.0, s.w, 150.0 * k, 0, 0.0, 0.02, 0.04, 0.10, 0.42 * d, 0.0);
                quadc(s, &loc, 0.0, 620.0 * k, s.w, 460.0 * k, 0, 0.0, 0.02, 0.04, 0.10, 0.80 * d, 0.0);
                if s.pt[4] != 0 { quadc(s, &loc, 72.0 * k, 676.0 * k, 1400.0 * k, 190.0 * k, s.pt[4], 1.0, d, d, d, 1.0, 0.0); }
                if s.pt[5] != 0 { quadc(s, &loc, 72.0 * k, 868.0 * k, 1776.0 * k, 76.0 * k, s.pt[5], 1.0, d, d, d, 1.0, 0.0); }
                if s.pt[6] != 0 { quadc(s, &loc, 64.0 * k, 946.0 * k, 1792.0 * k, 102.0 * k, s.pt[6], 1.0, d, d, d, 1.0, 0.0); }
            } else if (f & 8) != 0 {
                quadc(s, &loc, 0.0, 820.0 * k, s.w, 260.0 * k, 0, 0.0, 0.02, 0.04, 0.10, 0.72 * d, 0.0);
                if s.pt[5] != 0 { quadc(s, &loc, 72.0 * k, 930.0 * k, 1776.0 * k, 96.0 * k, s.pt[5], 1.0, d, d, d, 1.0, 0.0); }
            }
            if (f & 16) != 0 && s.pt[7] != 0 {
                let sy = if s.pl_up { 768.0 * k } else { 948.0 * k };
                quadc(s, &loc, 72.0 * k, sy, 420.0 * k, 88.0 * k, s.pt[7], 1.0, d, d, d, 1.0, 0.0);
            }
            if (f & 32) != 0 && s.pt[8] != 0 {
                let py = if s.pl_up { 724.0 * k } else { 904.0 * k };
                quadc(s, &loc, 1228.0 * k, py, 620.0 * k, 136.0 * k, s.pt[8], 1.0, d, d, d, 1.0, 0.0);
            }
            if (f & 512) != 0 {
                quadc(s, &loc, 0.0, 0.0, s.w, s.h, 0, 0.0, 0.02, 0.03, 0.08, 0.50 * d, 0.0);
                quadc(s, &loc, 1140.0 * k, 28.0 * k, 744.0 * k, 1024.0 * k, 0, 0.0, 0.048 * d, 0.070 * d, 0.160 * d, 0.95, 24.0 * k);
                quadc(s, &loc, 1140.0 * k, 28.0 * k, 744.0 * k, 1024.0 * k, 0, 3.0, 1.0, 1.0, 1.0, 0.14, 24.0 * k);
                if s.pt[12] != 0 { quadc(s, &loc, 1168.0 * k, 46.0 * k, 688.0 * k, 156.0 * k, s.pt[12], 1.0, d, d, d, 1.0, 0.0); }
                if s.pl_dsel < 8 { anim |= ease(&mut s.pl_py, s.pl_dsel as f32, dt); }
                for i in 0..s.pl_dcnt.min(8) {
                    let rx = 1168.0 * k;
                    let ry = (212.0 + i as f32 * 102.0) * k;
                    let rw = 688.0 * k;
                    let rh = 92.0 * k;
                    let on = i == s.pl_dsel;
                    let (cr, cg, cb, ca) = if on { (0.14 * d, 0.19 * d, 0.38 * d, 0.95) } else { (0.08 * d, 0.115 * d, 0.24 * d, 0.80) };
                    quadc(s, &loc, rx, ry, rw, rh, 0, 0.0, cr, cg, cb, ca, 18.0 * k);
                    if s.pt[13 + i] != 0 { quadc(s, &loc, rx, ry, rw, rh, s.pt[13 + i], 1.0, d, d, d, 1.0, 18.0 * k); }
                }
                if s.pl_dcnt > 0 && s.pl_dsel < 8 {
                    let gy = (212.0 + s.pl_py * 102.0) * k;
                    quadc(s, &loc, 1168.0 * k, gy, 688.0 * k, 92.0 * k, 0, 2.0, 1.0, 1.0, 1.0, 1.0, 18.0 * k);
                }
            }
            if (f & 1024) != 0 {
                quadc(s, &loc, 0.0, 0.0, s.w, s.h, 0, 0.0, 0.0, 0.0, 0.0, 0.56 * d, 0.0);
                quadc(s, &loc, 440.0 * k, 60.0 * k, 1040.0 * k, 860.0 * k, 0, 0.0, 0.052 * d, 0.075 * d, 0.165 * d, 0.96, 26.0 * k);
                quadc(s, &loc, 440.0 * k, 60.0 * k, 1040.0 * k, 860.0 * k, 0, 3.0, 1.0, 1.0, 1.0, 0.16, 26.0 * k);
                if s.pt[24] != 0 { quadc(s, &loc, 472.0 * k, 84.0 * k, 976.0 * k, 140.0 * k, s.pt[24], 1.0, d, d, d, 1.0, 0.0); }
                anim |= ease(&mut s.pl_my, s.pl_msel as f32, dt);
                for i in 0..s.pl_mcnt.min(8) {
                    let rx = 472.0 * k;
                    let ry = (236.0 + i as f32 * 82.0) * k;
                    let rw = 976.0 * k;
                    let rh = 72.0 * k;
                    let on = i == s.pl_msel;
                    let (cr, cg, cb, ca) = if on { (0.15 * d, 0.21 * d, 0.42 * d, 0.96) } else { (0.085 * d, 0.12 * d, 0.25 * d, 0.80) };
                    quadc(s, &loc, rx, ry, rw, rh, 0, 0.0, cr, cg, cb, ca, 16.0 * k);
                    if s.pt[25 + i] != 0 { quadc(s, &loc, rx, ry, rw, rh, s.pt[25 + i], 1.0, d, d, d, 1.0, 16.0 * k); }
                }
                if s.pl_mcnt > 0 {
                    let gy = (236.0 + s.pl_my * 82.0) * k;
                    quadc(s, &loc, 472.0 * k, gy, 976.0 * k, 72.0 * k, 0, 2.0, 1.0, 1.0, 1.0, 1.0, 16.0 * k);
                }
            }
            return 0;
        }
        anim |= ease(&mut s.py, s.ps as f32, dt);
        if s.pn >= 700 {
            if s.pt[0] != 0 {
                quadc(s, &loc, 0.0, 0.0, s.w, s.h, s.pt[0], 1.0, 1.0, 1.0, 1.0, 1.0, 0.0);
                quadc(s, &loc, 0.0, 0.0, s.w, s.h, 0, 5.0, 0.02, 0.028, 0.068, 0.94, 0.0);
            }
            if s.pt[1] != 0 { quadc(s, &loc, 96.0 * k, 56.0 * k, 680.0 * k, 170.0 * k, s.pt[1], 1.0, 1.0, 1.0, 1.0, 1.0, 0.0); }
            let cnt = (s.pn - 700).min(6);
            for i in 0..cnt {
                let y = (250.0 + i as f32 * 130.0) * k;
                let on = i == s.ps;
                let (cr, cg, cb, ca) = if on { (0.14, 0.19, 0.38, 0.92) } else { (0.075, 0.105, 0.23, 0.72) };
                quadc(s, &loc, 96.0 * k, y, 520.0 * k, 114.0 * k, 0, 0.0, cr, cg, cb, ca, 22.0 * k);
                if s.pt[2 + i] != 0 { quadc(s, &loc, 96.0 * k, y, 520.0 * k, 114.0 * k, s.pt[2 + i], 1.0, 1.0, 1.0, 1.0, 1.0, 22.0 * k); }

            }
            if cnt > 0 {
                let gy = (250.0 + s.py * 130.0) * k;
                quadc(s, &loc, 96.0 * k, gy, 520.0 * k, 114.0 * k, 0, 2.0, 1.0, 1.0, 1.0, 1.0, 22.0 * k);
            }
            if s.pt[10] != 0 { quadc(s, &loc, 96.0 * k, 1004.0 * k, 820.0 * k, 44.0 * k, s.pt[10], 1.0, 1.0, 1.0, 1.0, 0.8, 0.0); }
            return if anim { 1 } else { 0 };
        }
        if s.pn >= 600 {
            if s.pt[0] != 0 { quadc(s, &loc, 70.0 * k, 240.0 * k, 480.0 * k, 540.0 * k, s.pt[0], 1.0, 1.0, 1.0, 1.0, 1.0, 0.0); }
            let cnt = (s.pn - 600).min(7);
            let mut y = 84.0 * k;
            for i in 0..cnt {
                if s.pt[12 + i] != 0 {
                    if i > 0 { y += 14.0 * k; }
                    quadc(s, &loc, 636.0 * k, y, 640.0 * k, 32.0 * k, s.pt[12 + i], 1.0, 1.0, 1.0, 1.0, 0.9, 0.0);
                    y += 40.0 * k;
                }
                let on = i == s.ps;
                let (px, pw, ph, pr) = (610.0 * k, 1210.0 * k, 94.0 * k, 47.0 * k);
                if y + ph > s.h - 24.0 * k { break; }
                if on {
                    quadc(s, &loc, px, y, pw, ph, 0, 0.0, 0.95, 0.93, 0.98, 1.0, pr);
                } else {
                    quadc(s, &loc, px, y, pw, ph, 0, 0.0, 0.085, 0.12, 0.26, 0.80, pr);
                }
                if s.pt[2 + i] != 0 { quadc(s, &loc, px, y, pw, ph, s.pt[2 + i], 1.0, 1.0, 1.0, 1.0, 1.0, pr); }
                y += ph + 12.0 * k;
            }
            if cnt > 0 {
                let mut py_t = 84.0 * k;
                for j in 0..=s.ps.min(cnt - 1) {
                    if s.pt[12 + j] != 0 {
                        if j > 0 { py_t += 14.0 * k; }
                        py_t += 40.0 * k;
                    }
                    if j < s.ps { py_t += 94.0 * k + 12.0 * k; }
                }
                anim |= ease(&mut s.px, py_t, dt);
                quadc(s, &loc, 610.0 * k, s.px, 1210.0 * k, 94.0 * k, 0, 2.0, 1.0, 1.0, 1.0, 0.95, 47.0 * k);
            }
            if s.pt[11] != 0 { quadc(s, &loc, 636.0 * k, 1020.0 * k, 1160.0 * k, 40.0 * k, s.pt[11], 1.0, 1.0, 1.0, 1.0, 0.85, 0.0); }
            return if anim { 1 } else { 0 };
        }
        if s.pn >= 500 {
            if s.pt[0] != 0 { quadc(s, &loc, 0.0, 0.0, s.w, s.h, s.pt[0], 1.0, 1.0, 1.0, 1.0, 0.85, 0.0); }
            quadc(s, &loc, 0.0, 0.0, s.w, s.h, 0, 5.0, 0.02, 0.03, 0.09, 0.92, 0.0);
            if s.pt[1] != 0 { quadc(s, &loc, 70.0 * k, 180.0 * k, 640.0 * k, 620.0 * k, s.pt[1], 1.0, 1.0, 1.0, 1.0, 1.0, 0.0); }
            let (px, py, pw, ph) = (750.0 * k, 46.0 * k, 1100.0 * k, 988.0 * k);
            quadc(s, &loc, px, py, pw, ph, 0, 0.0, 0.055, 0.082, 0.185, 0.84, 26.0 * k);
            for i in 0..s.chip_cnt.min(8) {
                let cx = px + 28.0 * k + s.cx_chip[i] * k;
                let cw = s.cw_chip[i] * k;
                let cy = py + 24.0 * k;
                let ch = 52.0 * k;
                let on_foc = s.st_area == 0 && i == s.chip_foc;
                let is_act = i == s.chip_act;
                if on_foc {
                    quadc(s, &loc, cx, cy, cw, ch, 0, 0.0, 0.95, 0.93, 0.98, 1.0, 26.0 * k);
                    if s.pt[2 + i] != 0 { quadc(s, &loc, cx, cy, cw, ch, s.pt[2 + i], 4.0, 0.08, 0.06, 0.16, 1.0, 0.0); }
                } else {
                    let (cr, cg, cb, ca) = if is_act { (0.20, 0.28, 0.52, 0.9) } else { (0.10, 0.14, 0.28, 0.78) };
                    quadc(s, &loc, cx, cy, cw, ch, 0, 0.0, cr, cg, cb, ca, 26.0 * k);
                    if s.pt[2 + i] != 0 { quadc(s, &loc, cx, cy, cw, ch, s.pt[2 + i], 4.0, 1.0, 1.0, 1.0, 0.95, 0.0); }
                    if is_act { quadc(s, &loc, cx, cy, cw, ch, 0, 3.0, 1.0, 1.0, 1.0, 0.45, 26.0 * k); }
                }
                let st = s.cs_chip[i];
                if st > 0 {
                    let (dr, dg, db) = match st { 1 => (0.29, 0.87, 0.50), 2 => (0.98, 0.75, 0.14), _ => (0.94, 0.27, 0.27) };
                    quadc(s, &loc, cx + cw - 18.0 * k, cy + 12.0 * k, 8.0 * k, 8.0 * k, 0, 0.0, dr, dg, db, 1.0, 4.0 * k);
                }
            }
            let n_items = s.pn - 500;
            if n_items == 0 && s.pt[23] != 0 {
                quadc(s, &loc, px + 140.0 * k, py + 420.0 * k, 820.0 * k, 120.0 * k, s.pt[23], 1.0, 1.0, 1.0, 1.0, 1.0, 0.0);
                return if anim { 1 } else { 0 };
            }
            let mut y = py + 104.0 * k;
            for i in 0..n_items.min(5) {
                let card_h = 156.0 * k;
                let card_w = pw - 56.0 * k;
                let cx = px + 28.0 * k;
                let focused = s.st_area == 1 && i == s.ps;
                let (cr, cg, cb, ca) = if focused { (0.13, 0.18, 0.36, 0.94) } else { (0.085, 0.12, 0.25, 0.82) };
                quadc(s, &loc, cx, y, card_w, card_h, 0, 0.0, cr, cg, cb, ca, 18.0 * k);
                if s.pt[12 + i] != 0 { quadc(s, &loc, cx, y, card_w, card_h, s.pt[12 + i], 1.0, 1.0, 1.0, 1.0, 1.0, 18.0 * k); }

                y += card_h + 14.0 * k;
            }
            if s.st_area == 1 && n_items > 0 {
                let gy = py + 104.0 * k + s.py * (156.0 + 14.0) * k;
                quadc(s, &loc, px + 28.0 * k, gy, pw - 56.0 * k, 156.0 * k, 0, 2.0, 1.0, 1.0, 1.0, 1.0, 18.0 * k);
            }
            return if anim { 1 } else { 0 };
        }
        if s.pn >= 400 {
            if s.pt[0] != 0 { quadc(s, &loc, 320.0 * k, 0.0, s.w - 320.0 * k, s.h, s.pt[0], 1.0, 1.0, 1.0, 1.0, 1.0, 0.0); }
            quadc(s, &loc, 0.0, 0.0, s.w, s.h, 0, 5.0, 0.02, 0.028, 0.068, 0.86, 0.0);
            if s.pt[1] != 0 { quadc(s, &loc, 100.0 * k, 64.0 * k, 860.0 * k, 460.0 * k, s.pt[1], 1.0, 1.0, 1.0, 1.0, 1.0, 0.0); }
            let cnt = (s.pn - 400).min(8);
            let (y0, step) = (548.0 * k, 68.0 * k);
            if cnt > 0 { quadc(s, &loc, 100.0 * k, y0 + s.py * step, 580.0 * k, 60.0 * k, 0, 0.0, 0.95, 0.93, 0.98, 1.0, 30.0 * k); }
            for i in 0..cnt {
                if s.pt[2 + i] != 0 {
                    let on = i == s.ps;
                    let (r, g, b) = if on { (0.08, 0.06, 0.16) } else { (1.0, 1.0, 1.0) };
                    quadc(s, &loc, 114.0 * k, y0 + i as f32 * step, 550.0 * k, 60.0 * k, s.pt[2 + i], 4.0, r, g, b, 1.0, 0.0);
                }
            }
            return if anim { 1 } else { 0 };
        }
        if s.pn >= 300 {
            if s.pt[0] != 0 { quadc(s, &loc, 0.0, 0.0, 1920.0 * k, 170.0 * k, s.pt[0], 1.0, 1.0, 1.0, 1.0, 1.0, 0.0); }
            if s.pt[1] != 0 { quadc(s, &loc, 0.0, 190.0 * k, 500.0 * k, 900.0 * k, s.pt[1], 1.0, 1.0, 1.0, 1.0, 1.0, 0.0); }
            for i in 0..(s.pn - 300).min(15) {
                let x = (534.0 + (i % 5) as f32 * 266.0) * k;
                let y = (190.0 + (i / 5) as f32 * 412.0) * k;
                quadc(s, &loc, x, y, 250.0 * k, 390.0 * k, 0, 0.0, 0.075, 0.105, 0.215, 0.9, 16.0 * k);
                if s.pt[2 + i] != 0 { quadc(s, &loc, x, y, 250.0 * k, 390.0 * k, s.pt[2 + i], 1.0, 1.0, 1.0, 1.0, 1.0, 16.0 * k); }
                if i == s.ps { quadc(s, &loc, x, y, 250.0 * k, 390.0 * k, 0, 2.0, 1.0, 1.0, 1.0, 1.0, 16.0 * k); }
            }
            return if anim { 1 } else { 0 };
        }
        if s.pn >= 200 {
            if s.pt[0] != 0 { quadc(s, &loc, 90.0 * k, 38.0 * k, 700.0 * k, 70.0 * k, s.pt[0], 1.0, 1.0, 1.0, 1.0, 1.0, 0.0); }
            if s.pt[1] != 0 { quadc(s, &loc, 1140.0 * k, 0.0, 780.0 * k, 540.0 * k, s.pt[1], 1.0, 1.0, 1.0, 1.0, 1.0, 0.0); }
            if s.pt[14] != 0 { quadc(s, &loc, 1320.0 * k, 450.0 * k, 560.0 * k, 460.0 * k, s.pt[14], 1.0, 1.0, 1.0, 1.0, 1.0, 0.0); }
            for i in 0..(s.pn - 200).min(12) {
                let x = (90.0 + (i % 4) as f32 * 290.0) * k;
                let y = (132.0 + (i / 4) as f32 * 405.0) * k;
                quadc(s, &loc, x, y, 272.0 * k, 385.0 * k, 0, 0.0, 0.075, 0.105, 0.215, 0.9, 16.0 * k);
                if s.pt[2 + i] != 0 { quadc(s, &loc, x, y, 272.0 * k, 385.0 * k, s.pt[2 + i], 1.0, 1.0, 1.0, 1.0, 1.0, 16.0 * k); }

            }
            let gcnt = (s.pn - 200).min(12);
            if gcnt > 0 && s.ps < gcnt {
                let gx_t = (90.0 + (s.ps % 4) as f32 * 290.0) * k;
                let gy_t = (132.0 + (s.ps / 4) as f32 * 405.0) * k;
                anim |= ease(&mut s.px, gx_t, dt);
                anim |= ease(&mut s.pl_my, gy_t, dt);
                quadc(s, &loc, s.px, s.pl_my, 272.0 * k, 385.0 * k, 0, 2.0, 1.0, 1.0, 1.0, 1.0, 16.0 * k);
            }
            return if anim { 1 } else { 0 };
        }
        if s.pn >= 100 {
            if s.pt[0] != 0 {
                quadc(s, &loc, -20.0, -20.0, s.w + 40.0, s.h + 40.0, s.pt[0], 1.0, 1.0, 1.0, 1.0, 0.65, 0.0);
                quadc(s, &loc, 0.0, 0.0, s.w, s.h, 0, 0.0, 0.02, 0.03, 0.08, 0.62, 0.0);
            }
            if s.pt[1] != 0 { quadc(s, &loc, 110.0 * k, 80.0 * k, 540.0 * k, 180.0 * k, s.pt[1], 1.0, 1.0, 1.0, 1.0, 1.0, 0.0); }
            for i in 0..s.ep_sc.min(6) {
                let sy = (280.0 + i as f32 * 80.0) * k;
                let on = i == s.ep_ss;
                let (cr, cg, cb, ca) = if on { (0.26, 0.34, 0.62, 0.92) } else { (0.09, 0.13, 0.27, 0.72) };
                quadc(s, &loc, 110.0 * k, sy, 520.0 * k, 64.0 * k, 0, 0.0, cr, cg, cb, ca, 32.0 * k);
                if on { quadc(s, &loc, 110.0 * k, sy, 520.0 * k, 64.0 * k, 0, 3.0, 1.0, 1.0, 1.0, 0.5, 32.0 * k); }
                if s.pt[10 + i] != 0 { quadc(s, &loc, 110.0 * k, sy, 520.0 * k, 64.0 * k, s.pt[10 + i], 1.0, 1.0, 1.0, 1.0, 1.0, 0.0); }
            }
            if s.pt[16] != 0 { quadc(s, &loc, 740.0 * k, 82.0 * k, 820.0 * k, 68.0 * k, s.pt[16], 1.0, 1.0, 1.0, 1.0, 1.0, 0.0); }
            for i in 0..(s.pn - 100).min(4) {
                let y = (168.0 + i as f32 * 224.0) * k;
                quadc(s, &loc, 740.0 * k, y, 368.0 * k, 200.0 * k, 0, 0.0, 0.075, 0.105, 0.215, 0.9, 16.0 * k);
                if s.pt[2 + i] != 0 { quadc(s, &loc, 740.0 * k, y, 368.0 * k, 200.0 * k, s.pt[2 + i], 1.0, 1.0, 1.0, 1.0, 1.0, 16.0 * k); }
                if s.pt[6 + i] != 0 { quadc(s, &loc, 1136.0 * k, y + 6.0 * k, 700.0 * k, 188.0 * k, s.pt[6 + i], 1.0, 1.0, 1.0, 1.0, 1.0, 0.0); }
            }
            quadc(s, &loc, 740.0 * k, (168.0 * k) + s.py * 224.0 * k, 368.0 * k, 200.0 * k, 0, 2.0, 1.0, 1.0, 1.0, 1.0, 16.0 * k);
            return if anim { 1 } else { 0 };
        }
        let (y0, step) = (560.0 * k, 68.0 * k);
        if s.pt[0] != 0 {
            quadc(s, &loc, -20.0, -20.0, s.w + 40.0, s.h + 40.0, s.pt[0], 1.0, 1.0, 1.0, 1.0, 1.0, 0.0);
            quadc(s, &loc, 0.0, 0.0, s.w, s.h, 0, 5.0, 0.02, 0.03, 0.08, 0.9, 0.0);
        }
        if s.pt[1] != 0 { quadc(s, &loc, 190.0 * k, 70.0 * k, 1100.0 * k, 460.0 * k, s.pt[1], 1.0, 1.0, 1.0, 1.0, 1.0, 0.0); }
        if s.pn > 0 { quadc(s, &loc, 190.0 * k, y0 + s.py * step, 690.0 * k, 64.0 * k, 0, 0.0, 0.94, 0.91, 0.97, 1.0, 32.0 * k); }
        for i in 0..s.pn.min(8) {
            let dark = if i == s.ps { 4.0 } else { 1.0 };
            if s.pt[2 + i] != 0 {
                let (r, g, b) = if i == s.ps { (0.08, 0.06, 0.16) } else { (1.0, 1.0, 1.0) };
                quadc(s, &loc, 204.0 * k, y0 + i as f32 * step, 900.0 * k, 64.0 * k, s.pt[2 + i], dark, r, g, b, 1.0, 0.0);
            }
        }
        return if anim { 1 } else { 0 };
    }

    let (pw, wide, ph, sp, x0) = (306.0 * k, 854.0 * k, 480.0 * k, 18.0 * k, 70.0 * k);
    let before: f32 = s.rows.iter().take(s.row).map(|r| height(r, k)).sum();
    let anchor: f32 = match s.rows.get(s.row) {
        Some(r) if r.hero => 126.0, Some(r) if r.chips => 808.0, _ => 145.0,
    } * k;
    anim |= ease(&mut s.y, 126.0 * k + before - anchor, dt);
    let mut top = 126.0 * k - s.y;

    for i in 0..s.rows.len() {
        let active = i == s.row && !s.top;
        let r = &mut s.rows[i];
        let col = r.col as f32;
        anim |= spring(&mut r.pos, &mut r.vel, col, dt);
        anim |= ease(&mut r.focus, if active { 1.0 } else { 0.0 }, dt);
        let y0 = top;
        top += height(r, k);
        let r = &s.rows[i];
        if y0 > s.h || top < 0.0 { continue; }
        if i < s.row && s.rows.get(s.row).map_or(false, |a| !a.hero && !a.chips) { continue; }

        if r.hero {
            let (hw, hh, hr) = (s.w - 140.0 * k, 790.0 * k, 26.0 * k);
            let base = (r.pos.floor().max(0.0) as usize).min(r.cards.len().saturating_sub(1));
            let frac = (r.pos - base as f32).clamp(0.0, 1.0);
            if r.cards.get(r.col).map_or(true, |c| c.wide == 0) { quadc(s, &loc, x0, y0, hw, hh, 0, 0.0, 0.07, 0.10, 0.21, 0.92, hr); }
            if frac <= 0.03 || frac >= 0.97 {
                let idx = if frac >= 0.97 && base + 1 < r.cards.len() { base + 1 } else { base };
                if let Some(c) = r.cards.get(idx) {
                    if c.wide != 0 { quadc(s, &loc, x0, y0, hw, hh, c.wide, 1.0, 1.0, 1.0, 1.0, 1.0, hr); }
                }
            } else {
                for (j, a) in [(base, 1.0 - frac), (base + 1, frac)] {
                    if let Some(c) = r.cards.get(j) {
                        if c.wide != 0 { quadc(s, &loc, x0, y0, hw, hh, c.wide, 1.0, 1.0, 1.0, 1.0, a, hr); }
                    }
                }
            }
            if let Some(c) = r.cards.get(r.col) {
                if c.info != 0 { quadc(s, &loc, x0 + 82.0 * k, y0 + 235.0 * k, 780.0 * k, 400.0 * k, c.info, 1.0, 1.0, 1.0, 1.0, 1.0, 0.0); }
            }
            let bw = s.detw * k;
            quadc(s, &loc, x0 + 82.0 * k, y0 + 654.0 * k, bw, 72.0 * k, 0, 0.0, 0.95, 0.93, 0.98, if active { 1.0 } else { 0.85 }, 36.0 * k);
            if s.pt[17] != 0 { quadc(s, &loc, x0 + 82.0 * k, y0 + 654.0 * k, bw, 72.0 * k, s.pt[17], 4.0, 0.08, 0.06, 0.16, 1.0, 36.0 * k); }
            let cnt = r.cards.len();
            if cnt > 1 {
                let mut dx = x0 + hw - 64.0 * k;
                for d in (0..cnt).rev() {
                    let is_on = d == r.col;
                    let dw = if is_on { 26.0 * k } else { 8.0 * k };
                    dx -= dw;
                    quadc(s, &loc, dx, y0 + hh - 38.0 * k, dw, 8.0 * k, 0, 0.0, 1.0, 1.0, 1.0, if is_on { 0.95 } else { 0.35 }, 4.0 * k);
                    dx -= 10.0 * k;
                }
            }
            if active { quadc(s, &loc, x0, y0, hw, hh, 0, 2.0, 1.0, 1.0, 1.0, 1.0, hr); }
        } else if r.chips {
            let off = (r.pos - 5.0).max(0.0);
            for (j, c) in r.cards.iter().enumerate() {
                let x = 70.0 * k + (j as f32 - off) * 266.0 * k;
                let on = active && j == r.col;
                let (cr, cg, cb, ca) = if on { (0.14, 0.20, 0.40, 0.88) } else { (0.075, 0.105, 0.22, 0.72) };
                quadc(s, &loc, x, y0, 248.0 * k, 110.0 * k, 0, 0.0, cr, cg, cb, ca, 18.0 * k);
                if c.poster != 0 { quadc(s, &loc, x, y0, 248.0 * k, 110.0 * k, c.poster, 1.0, 1.0, 1.0, 1.0, if on { 1.0 } else { 0.85 }, 18.0 * k); }
                if on { quadc(s, &loc, x, y0, 248.0 * k, 110.0 * k, 0, 2.0, 1.0, 1.0, 1.0, 1.0, 18.0 * k); }
            }
        } else {
            let dim = 0.58 + 0.42 * r.focus;
            if r.title != 0 { quadc(s, &loc, 72.0 * k, y0 - 4.0 * k, 800.0 * k, 46.0 * k, r.title, 1.0, 1.0, 1.0, 1.0, dim, 0.0); }
            let y = y0 + 50.0 * k;
            let crd = 18.0 * k;
            for (j, c) in r.cards.iter().enumerate() {
                let d = j as f32 - r.pos;
                let g = (1.0 - d.abs()).max(0.0);
                let x = x0 + d * (pw + sp) + (wide - pw) * d.clamp(0.0, 1.0);
                let w = pw + (wide - pw) * g;
                if c.poster == 0 { quadc(s, &loc, x, y, w, ph, 0, 0.0, 0.075, 0.105, 0.215, 0.92, crd); }
                if c.poster != 0 && (c.wide == 0 || g < 0.99) { quadc(s, &loc, x, y, w, ph, c.poster, 1.0, 1.0, 1.0, 1.0, 1.0, crd); }
                if c.wide != 0 && g > 0.01 { quadc(s, &loc, x, y, w, ph, c.wide, 1.0, 1.0, 1.0, 1.0, g, crd); }
                if c.prog > 0.01 {
                    let bx = x + 16.0 * k; let bw = (w - 32.0 * k).max(0.0); let by = y + ph - 14.0 * k;
                    quadc(s, &loc, bx, by, bw, 5.0 * k, 0, 0.0, 1.0, 1.0, 1.0, 0.25, 2.5 * k);
                    quadc(s, &loc, bx, by, bw * c.prog.clamp(0.0, 1.0), 5.0 * k, 0, 0.0, 0.95, 0.95, 1.0, 0.95, 2.5 * k);
                }
                if c.info != 0 && j == r.col && r.focus > 0.01 {
                    quadc(s, &loc, x0, y + ph + 16.0 * k, 900.0 * k, 165.0 * k, c.info, 1.0, 1.0, 1.0, 1.0, g * r.focus, 0.0);
                }
            }
            if r.focus > 0.01 { quadc(s, &loc, x0, y, wide, ph, 0, 2.0, 1.0, 1.0, 1.0, r.focus, crd); }
        }
    }

    let low = !s.top && s.rows.get(s.row).map_or(false, |a| !a.hero && !a.chips);
    anim |= ease(&mut s.bar, if low { 1.0 } else { 0.0 }, dt);
    let up = 150.0 * k * s.bar;

    let (av_x, av_y) = (70.0 * k, 26.0 * k - up);
    quadc(s, &loc, av_x, av_y, 72.0 * k, 72.0 * k, 0, 0.0, 0.08, 0.11, 0.24, 0.88, 36.0 * k);
    if s.tabs[0] != 0 { quadc(s, &loc, av_x + 4.0 * k, av_y + 4.0 * k, 64.0 * k, 64.0 * k, s.tabs[0], 1.0, 1.0, 1.0, 1.0, 1.0, 32.0 * k); }
    if s.top && s.tab == 0 { quadc(s, &loc, av_x, av_y, 72.0 * k, 72.0 * k, 0, 2.0, 1.0, 1.0, 1.0, 1.0, 36.0 * k); }

    quadc(s, &loc, s.p1x * k, 32.0 * k - up, s.p1w * k, 68.0 * k, 0, 0.0, 0.075, 0.11, 0.23, 0.78, 34.0 * k);
    quadc(s, &loc, s.p2x * k, 32.0 * k - up, s.p2w * k, 68.0 * k, 0, 0.0, 0.075, 0.11, 0.23, 0.78, 34.0 * k);

    let hi_target = if s.top && s.tab >= 1 { s.tab } else { s.ftab };
    anim |= ease(&mut s.tx, hi_target as f32, dt);
    if !s.top || s.tab >= 1 {
        let a = (s.tx.floor() as usize).clamp(1, 7);
        let b = (a + 1).clamp(1, 7);
        let f = (s.tx - a as f32).clamp(0.0, 1.0);
        let hc = s.tcx[a] + (s.tcx[b] - s.tcx[a]) * f;
        let hw = s.tcw[a] + (s.tcw[b] - s.tcw[a]) * f;
        let ha = if s.top { 1.0 } else { 0.24 };
        quadc(s, &loc, (hc - hw * 0.5) * k, 40.0 * k - up, hw * k, 52.0 * k, 0, 0.0, 0.95, 0.93, 0.98, ha, 26.0 * k);
    }
    for t in 1..8 {
        if s.tabs[t] != 0 {
            let dark = s.top && t == s.tab;
            let (tr, tg, tb) = if dark { (0.08, 0.06, 0.16) } else { (1.0, 1.0, 1.0) };
            let tw = s.tcw[t].max(200.0);
            quadc(s, &loc, (s.tcx[t] - tw * 0.5) * k, 36.0 * k - up, tw * k, 60.0 * k, s.tabs[t], 4.0, tr, tg, tb, 1.0, 0.0);
        }
    }

    let open = if s.menu > 0 { 1.0 } else { 0.0 };
    anim |= ease(&mut s.ma, open, dt);
    if s.ma > 0.01 {
        let x = s.w - 560.0 * k * s.ma;
        quadc(s, &loc, 0.0, 0.0, s.w, s.h, 0, 0.0, 0.0, 0.0, 0.0, 0.55 * s.ma, 0.0);
        quadc(s, &loc, x, 0.0, 580.0 * k, s.h, 0, 0.0, 0.055, 0.08, 0.17, 0.96 * s.ma, 0.0);
        for i in 0..s.menu {
            let y = 360.0 * k + i as f32 * 98.0 * k;
            if i == s.sel {
                quadc(s, &loc, x + 40.0 * k, y, 480.0 * k, 78.0 * k, 0, 0.0, 0.95, 0.93, 0.98, s.ma, 20.0 * k);
                if s.mt[i] != 0 { quadc(s, &loc, x + 40.0 * k, y, 480.0 * k, 78.0 * k, s.mt[i], 4.0, 0.08, 0.06, 0.16, s.ma, 0.0); }
            } else {
                quadc(s, &loc, x + 40.0 * k, y, 480.0 * k, 78.0 * k, 0, 0.0, 0.09, 0.13, 0.26, 0.8 * s.ma, 20.0 * k);
                if s.mt[i] != 0 { quadc(s, &loc, x + 40.0 * k, y, 480.0 * k, 78.0 * k, s.mt[i], 4.0, 1.0, 1.0, 1.0, s.ma, 0.0); }
            }
        }
    }
    if anim { 1 } else { 0 }
}});


jni!(Java_com_nuvio_tv_ui_rust_Native_menu(count: i32) {
    let mut s = S.lock().unwrap(); s.menu = (count as usize).min(3); s.sel = 0;
});
jni!(Java_com_nuvio_tv_ui_rust_Native_page(count: i32, sel: i32) {
    let mut s = S.lock().unwrap(); s.page = true; s.pn = count.max(0) as usize; s.ps = sel.max(0) as usize;
});
jni!(Java_com_nuvio_tv_ui_rust_Native_pageTex(slot: i32, id: i32) {
    let mut s = S.lock().unwrap(); if let Some(t) = s.pt.get_mut(slot as usize) { *t = id as u32; }
});

jni!(Java_com_nuvio_tv_ui_rust_Native_restoreFocus(row: i32, col: i32) {
    let mut s = S.lock().unwrap();
    if s.rows.is_empty() { return; }
    let r = (row.max(0) as usize).min(s.rows.len() - 1);
    s.row = r;
    if let Some(rw) = s.rows.get_mut(r) {
        if !rw.cards.is_empty() {
            let c = (col.max(0) as usize).min(rw.cards.len() - 1);
            rw.col = c;
            rw.pos = c as f32;
            rw.vel = 0.0;
        }
    }
});

jni!(Java_com_nuvio_tv_ui_rust_Native_playerHud(flags: i32, dcnt: i32, dsel: i32, mcnt: i32, msel: i32, up: i32, dim: f32) {
    let mut s = S.lock().unwrap();
    s.page = true;
    s.pn = 800;
    s.pl_flags = flags;
    s.pl_dcnt = dcnt.max(0) as usize;
    s.pl_dsel = dsel.max(0) as usize;
    s.pl_mcnt = mcnt.max(0) as usize;
    s.pl_msel = msel.max(0) as usize;
    s.pl_up = up != 0;
    s.pl_dim = dim.clamp(0.1, 1.0);
});
