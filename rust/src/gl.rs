use std::ffi::CString;
use std::os::raw::c_void;

pub const GL_TRIANGLES: u32 = 0x0004;
pub const GL_TRIANGLE_STRIP: u32 = 0x0005;
pub const GL_ONE: u32 = 1;
pub const GL_ONE_MINUS_SRC_ALPHA: u32 = 0x0303;
pub const GL_BLEND: u32 = 0x0BE2;
pub const GL_SCISSOR_TEST: u32 = 0x0C11;
pub const GL_UNPACK_ALIGNMENT: u32 = 0x0CF5;
pub const GL_TEXTURE_2D: u32 = 0x0DE1;
pub const GL_UNSIGNED_BYTE: u32 = 0x1401;
pub const GL_FLOAT: u32 = 0x1406;
pub const GL_ALPHA: u32 = 0x1906;
pub const GL_LINEAR: i32 = 0x2601;
pub const GL_TEXTURE_MAG_FILTER: u32 = 0x2800;
pub const GL_TEXTURE_MIN_FILTER: u32 = 0x2801;
pub const GL_TEXTURE_WRAP_S: u32 = 0x2802;
pub const GL_TEXTURE_WRAP_T: u32 = 0x2803;
pub const GL_COLOR_BUFFER_BIT: u32 = 0x4000;
pub const GL_CLAMP_TO_EDGE: i32 = 0x812F;
pub const GL_ARRAY_BUFFER: u32 = 0x8892;
pub const GL_FRAGMENT_SHADER: u32 = 0x8B30;
pub const GL_VERTEX_SHADER: u32 = 0x8B31;

#[cfg_attr(target_os = "android", link(name = "GLESv2"))]
extern "C" {
    pub fn glCreateProgram() -> u32;
    pub fn glCreateShader(t: u32) -> u32;
    pub fn glShaderSource(s: u32, n: i32, p: *const *const u8, l: *const i32);
    pub fn glCompileShader(s: u32);
    pub fn glAttachShader(p: u32, s: u32);
    pub fn glBindAttribLocation(p: u32, i: u32, n: *const u8);
    pub fn glLinkProgram(p: u32);
    pub fn glUseProgram(p: u32);
    pub fn glGetUniformLocation(p: u32, n: *const u8) -> i32;
    pub fn glUniform1f(l: i32, a: f32);
    pub fn glUniform1i(l: i32, a: i32);
    pub fn glUniform2f(l: i32, a: f32, b: f32);
    pub fn glUniform4f(l: i32, a: f32, b: f32, c: f32, d: f32);
    pub fn glVertexAttribPointer(i: u32, s: i32, t: u32, n: u8, st: i32, p: *const c_void);
    pub fn glEnableVertexAttribArray(i: u32);
    pub fn glDrawArrays(m: u32, f: i32, c: i32);
    pub fn glGenTextures(n: i32, t: *mut u32);
    pub fn glBindTexture(t: u32, id: u32);
    pub fn glTexImage2D(t: u32, lvl: i32, intfmt: i32, w: i32, h: i32, b: i32, fmt: u32, ty: u32, p: *const c_void);
    pub fn glTexSubImage2D(t: u32, lvl: i32, x: i32, y: i32, w: i32, h: i32, fmt: u32, ty: u32, p: *const c_void);
    pub fn glTexParameteri(t: u32, p: u32, v: i32);
    pub fn glPixelStorei(p: u32, v: i32);
    pub fn glViewport(x: i32, y: i32, w: i32, h: i32);
    pub fn glScissor(x: i32, y: i32, w: i32, h: i32);
    pub fn glClearColor(r: f32, g: f32, b: f32, a: f32);
    pub fn glClear(m: u32);
    pub fn glEnable(c: u32);
    pub fn glDisable(c: u32);
    pub fn glBlendFunc(s: u32, d: u32);
    pub fn glBindBuffer(t: u32, b: u32);
}

const UI_VS: &str = "attribute vec2 p;uniform mediump vec4 r;uniform vec2 s;varying vec2 u;\
void main(){u=p;vec2 q=(r.xy+p*r.zw)/s*2.0-1.0;gl_Position=vec4(q.x,-q.y,0.0,1.0);}";

const UI_FS: &str = "precision mediump float;varying vec2 u;uniform sampler2D t;\
uniform mediump vec4 r;uniform vec4 c;uniform float m;uniform float rad;\
void main(){\
if(m>7.5){\
vec2 p1=(u-vec2(0.62,0.16))*vec2(0.75,1.05);\
float g=max(0.0,1.0-dot(p1,p1)*0.90);\
vec3 bg=mix(vec3(0.024,0.032,0.068),vec3(0.072,0.120,0.280),g*0.85);\
gl_FragColor=vec4(bg,1.0);return;\
}\
float a=1.0;float e=-10.0;\
if(m>1.5&&m<3.5){\
float R=clamp(rad,0.0,min(r.z,r.w)*0.5);\
vec2 d=abs((u-0.5)*r.zw)-r.zw*0.5+R;\
e=length(max(d,0.0))+min(max(d.x,d.y),0.0)-R;\
a=1.0-smoothstep(-1.0,1.0,e);\
}else if(rad>0.5){\
float R=clamp(rad,0.0,min(r.z,r.w)*0.5);\
vec2 d=abs((u-0.5)*r.zw)-r.zw*0.5+R;\
e=length(max(d,0.0))+min(max(d.x,d.y),0.0)-R;\
a=1.0-smoothstep(-0.8,0.8,e);\
}\
if(m>1.5&&m<3.5){\
float bw=(m<2.5)?3.2:1.5;\
float inner=smoothstep(-bw-0.9,-bw+0.9,e);\
float ba=a*inner*c.a;\
gl_FragColor=vec4(c.rgb*ba,ba);return;\
}\
if(m>4.5&&m<5.5){\
float sx=1.0-smoothstep(0.02,0.68,u.x);\
float sy=smoothstep(0.28,1.0,u.y);\
float sa=clamp(sx*0.88+sy*0.78,0.0,0.96)*c.a*a;\
gl_FragColor=vec4(c.rgb*sa,sa);return;\
}\
if(m>5.5&&m<6.5){\
float sy=smoothstep(0.0,1.0,u.y);\
float sa=sy*c.a*a;\
gl_FragColor=vec4(c.rgb*sa,sa);return;\
}\
vec4 o=(m>0.5)?texture2D(t,u)*c.a:vec4(c.rgb*c.a,c.a);\
gl_FragColor=o*a;\
}";

const TXT_VS: &str = "attribute vec2 p;attribute vec2 uv;attribute vec4 col;\
uniform vec2 s;varying vec2 v_uv;varying vec4 v_col;\
void main(){v_uv=uv;v_col=col;vec2 q=p/s*2.0-1.0;gl_Position=vec4(q.x,-q.y,0.0,1.0);}";

const TXT_FS: &str = "precision mediump float;varying vec2 v_uv;varying vec4 v_col;\
uniform sampler2D t;\
void main(){float a=texture2D(t,v_uv).a*v_col.a;gl_FragColor=vec4(v_col.rgb*a,a);}";

#[derive(Clone, Copy, Default)]
pub struct GlCtx {
    pub ui_prog: u32,
    pub ui_loc: [i32; 5],
    pub txt_prog: u32,
    pub txt_s: i32,
    pub txt_t: i32,
}

unsafe fn compile_shader(kind: u32, src: &str) -> u32 {
    let s = glCreateShader(kind);
    let c = CString::new(src).unwrap();
    let p = c.as_ptr() as *const u8;
    glShaderSource(s, 1, &p, std::ptr::null());
    glCompileShader(s);
    s
}

pub unsafe fn init_ctx() -> GlCtx {
    let ui = glCreateProgram();
    glAttachShader(ui, compile_shader(GL_VERTEX_SHADER, UI_VS));
    glAttachShader(ui, compile_shader(GL_FRAGMENT_SHADER, UI_FS));
    glBindAttribLocation(ui, 0, b"p\0".as_ptr());
    glLinkProgram(ui);
    let mut ui_loc = [0; 5];
    for (i, n) in [&b"r\0"[..], b"s\0", b"c\0", b"m\0", b"rad\0"].iter().enumerate() {
        ui_loc[i] = glGetUniformLocation(ui, n.as_ptr());
    }

    let tp = glCreateProgram();
    glAttachShader(tp, compile_shader(GL_VERTEX_SHADER, TXT_VS));
    glAttachShader(tp, compile_shader(GL_FRAGMENT_SHADER, TXT_FS));
    glBindAttribLocation(tp, 0, b"p\0".as_ptr());
    glBindAttribLocation(tp, 1, b"uv\0".as_ptr());
    glBindAttribLocation(tp, 2, b"col\0".as_ptr());
    glLinkProgram(tp);
    let txt_s = glGetUniformLocation(tp, b"s\0".as_ptr());
    let txt_t = glGetUniformLocation(tp, b"t\0".as_ptr());

    GlCtx { ui_prog: ui, ui_loc, txt_prog: tp, txt_s, txt_t }
}

pub unsafe fn use_ui(ctx: &GlCtx, w: f32, h: f32) {
    static UNIT_QUAD: [f32; 8] = [0.0, 0.0, 1.0, 0.0, 0.0, 1.0, 1.0, 1.0];
    glUseProgram(ctx.ui_prog);
    glBindBuffer(GL_ARRAY_BUFFER, 0);
    glEnableVertexAttribArray(0);
    glVertexAttribPointer(0, 2, GL_FLOAT, 0, 0, UNIT_QUAD.as_ptr() as *const c_void);
    glUniform2f(ctx.ui_loc[1], w, h);
}

#[allow(clippy::too_many_arguments)]
pub unsafe fn quad(ctx: &GlCtx, sw: f32, sh: f32, x: f32, y: f32, w: f32, h: f32, tex: u32, mode: f32, col: [f32; 4], rad: f32) {
    if w <= 0.0 || h <= 0.0 || x > sw || x + w < 0.0 || y > sh || y + h < 0.0 {
        return;
    }
    glBindTexture(GL_TEXTURE_2D, tex);
    glUniform4f(ctx.ui_loc[0], x, y, w, h);
    glUniform4f(ctx.ui_loc[2], col[0], col[1], col[2], col[3]);
    glUniform1f(ctx.ui_loc[3], mode);
    glUniform1f(ctx.ui_loc[4], rad);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
}
