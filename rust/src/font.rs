use std::collections::HashMap;
use std::os::raw::c_void;
use fontdue::{Font, FontSettings};
use crate::gl::*;

const ATLAS_SIZE: i32 = 1024;

#[derive(Clone, Copy)]
struct Glyph {
    u0: f32, v0: f32, u1: f32, v1: f32,
    w: f32, h: f32,
    xmin: f32, ymin: f32,
    adv: f32,
}

#[repr(C)]
#[derive(Clone, Copy)]
pub struct TextVert {
    pub x: f32, pub y: f32,
    pub u: f32, pub v: f32,
    pub r: f32, pub g: f32, pub b: f32, pub a: f32,
}

pub struct FontEngine {
    fonts: Vec<Font>,
    atlas_tex: u32,
    cx: i32,
    cy: i32,
    row_h: i32,
    glyphs: HashMap<(char, u16), Glyph>,
    verts: Vec<TextVert>,
}

impl Default for FontEngine {
    fn default() -> Self {
        Self {
            fonts: Vec::new(),
            atlas_tex: 0,
            cx: 1,
            cy: 1,
            row_h: 0,
            glyphs: HashMap::with_capacity(512),
            verts: Vec::with_capacity(4096),
        }
    }
}

impl FontEngine {
    pub fn load_bytes(&mut self, primary: &[u8], fallback: &[u8]) {
        self.fonts.clear();
        self.glyphs.clear();
        if !primary.is_empty() {
            if let Ok(f) = Font::from_bytes(primary, FontSettings::default()) {
                self.fonts.push(f);
            }
        }
        if !fallback.is_empty() {
            if let Ok(f) = Font::from_bytes(fallback, FontSettings::default()) {
                self.fonts.push(f);
            }
        }
        self.reset_atlas_layout();
    }

    pub fn invalidate_gl(&mut self) {
        self.atlas_tex = 0;
        self.glyphs.clear();
        self.reset_atlas_layout();
    }

    fn reset_atlas_layout(&mut self) {
        self.cx = 1;
        self.cy = 1;
        self.row_h = 0;
    }

    unsafe fn ensure_atlas(&mut self) {
        if self.atlas_tex != 0 { return; }
        let mut id = 0u32;
        glGenTextures(1, &mut id);
        glBindTexture(GL_TEXTURE_2D, id);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        let zeros = vec![0u8; (ATLAS_SIZE * ATLAS_SIZE) as usize];
        glTexImage2D(GL_TEXTURE_2D, 0, GL_ALPHA as i32, ATLAS_SIZE, ATLAS_SIZE, 0, GL_ALPHA, GL_UNSIGNED_BYTE, zeros.as_ptr() as *const c_void);
        self.atlas_tex = id;
    }

    unsafe fn get_glyph(&mut self, ch: char, px_u16: u16) -> Option<Glyph> {
        let key = (ch, px_u16);
        if let Some(g) = self.glyphs.get(&key) {
            return Some(*g);
        }
        if self.fonts.is_empty() { return None; }
        self.ensure_atlas();

        let font_idx = self.fonts.iter().position(|f| f.lookup_glyph_index(ch) != 0).unwrap_or(0);
        let (metrics, bitmap) = self.fonts[font_idx].rasterize(ch, px_u16 as f32);
        let gw = metrics.width as i32;
        let gh = metrics.height as i32;

        if gw == 0 || gh == 0 {
            let g = Glyph {
                u0: 0.0, v0: 0.0, u1: 0.0, v1: 0.0,
                w: 0.0, h: 0.0, xmin: metrics.xmin as f32, ymin: metrics.ymin as f32,
                adv: metrics.advance_width,
            };
            self.glyphs.insert(key, g);
            return Some(g);
        }

        if self.cx + gw + 2 >= ATLAS_SIZE {
            self.cx = 1;
            self.cy += self.row_h + 2;
            self.row_h = 0;
        }
        if self.cy + gh + 2 >= ATLAS_SIZE {
            self.glyphs.clear();
            self.reset_atlas_layout();
            let zeros = vec![0u8; (ATLAS_SIZE * ATLAS_SIZE) as usize];
            glBindTexture(GL_TEXTURE_2D, self.atlas_tex);
            glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
            glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, ATLAS_SIZE, ATLAS_SIZE, GL_ALPHA, GL_UNSIGNED_BYTE, zeros.as_ptr() as *const c_void);
        }

        let ax = self.cx;
        let ay = self.cy;
        self.cx += gw + 2;
        if gh > self.row_h { self.row_h = gh; }

        glBindTexture(GL_TEXTURE_2D, self.atlas_tex);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
        glTexSubImage2D(GL_TEXTURE_2D, 0, ax, ay, gw, gh, GL_ALPHA, GL_UNSIGNED_BYTE, bitmap.as_ptr() as *const c_void);

        let inv = 1.0 / ATLAS_SIZE as f32;
        let g = Glyph {
            u0: ax as f32 * inv,
            v0: ay as f32 * inv,
            u1: (ax + gw) as f32 * inv,
            v1: (ay + gh) as f32 * inv,
            w: gw as f32,
            h: gh as f32,
            xmin: metrics.xmin as f32,
            ymin: metrics.ymin as f32,
            adv: metrics.advance_width,
        };
        self.glyphs.insert(key, g);
        Some(g)
    }

    pub fn measure(&self, text: &str, px: f32) -> f32 {
        if self.fonts.is_empty() || text.is_empty() { return 0.0; }
        let px_f = px.round().max(10.0);
        let mut w = 0.0f32;
        for ch in text.chars() {
            if ch == '\n' { break; }
            if let Some(g) = self.glyphs.get(&(ch, px_f as u16)) {
                w += g.adv;
            } else {
                let fi = self.fonts.iter().position(|f| f.lookup_glyph_index(ch) != 0).unwrap_or(0);
                w += self.fonts[fi].metrics(ch, px_f).advance_width;
            }
        }
        w
    }

    pub unsafe fn draw_text(&mut self, x: f32, baseline_y: f32, px: f32, col: [f32; 4], text: &str) -> f32 {
        if self.fonts.is_empty() || text.is_empty() || col[3] <= 0.004 { return 0.0; }
        let px_u = (px.round().max(10.0) as u16).min(120);
        let mut pen_x = x;
        for ch in text.chars() {
            if ch == '\n' || ch == '\r' { continue; }
            if let Some(g) = self.get_glyph(ch, px_u) {
                if g.w > 0.0 && g.h > 0.0 {
                    let gx0 = pen_x + g.xmin;
                    let gy0 = baseline_y - (g.ymin + g.h);
                    let gx1 = gx0 + g.w;
                    let gy1 = gy0 + g.h;
                    let [r, gr, b, a] = col;
                    self.verts.push(TextVert { x: gx0, y: gy0, u: g.u0, v: g.v0, r, g: gr, b, a });
                    self.verts.push(TextVert { x: gx1, y: gy0, u: g.u1, v: g.v0, r, g: gr, b, a });
                    self.verts.push(TextVert { x: gx0, y: gy1, u: g.u0, v: g.v1, r, g: gr, b, a });
                    self.verts.push(TextVert { x: gx1, y: gy0, u: g.u1, v: g.v0, r, g: gr, b, a });
                    self.verts.push(TextVert { x: gx1, y: gy1, u: g.u1, v: g.v1, r, g: gr, b, a });
                    self.verts.push(TextVert { x: gx0, y: gy1, u: g.u0, v: g.v1, r, g: gr, b, a });
                }
                pen_x += g.adv;
            }
        }
        pen_x - x
    }

    pub unsafe fn draw_ellipsis(&mut self, x: f32, baseline_y: f32, px: f32, col: [f32; 4], text: &str, max_w: f32) -> f32 {
        if text.is_empty() || max_w <= 8.0 { return 0.0; }
        if self.measure(text, px) <= max_w {
            return self.draw_text(x, baseline_y, px, col, text);
        }
        let ell = "…";
        let ell_w = self.measure(ell, px);
        let target = (max_w - ell_w).max(0.0);
        let mut end = 0usize;
        let mut cur = 0.0f32;
        let px_f = px.round().max(10.0);
        for (idx, ch) in text.char_indices() {
            let fi = self.fonts.iter().position(|f| f.lookup_glyph_index(ch) != 0).unwrap_or(0);
            let adv = if !self.fonts.is_empty() { self.fonts[fi].metrics(ch, px_f).advance_width } else { px_f * 0.5 };
            if cur + adv > target { break; }
            cur += adv;
            end = idx + ch.len_utf8();
        }
        let w1 = self.draw_text(x, baseline_y, px, col, &text[..end]);
        let w2 = self.draw_text(x + w1, baseline_y, px, col, ell);
        w1 + w2
    }

    pub unsafe fn draw_centered(&mut self, cx: f32, baseline_y: f32, px: f32, col: [f32; 4], text: &str, max_w: f32) {
        let w = self.measure(text, px).min(max_w);
        self.draw_ellipsis(cx - w * 0.5, baseline_y, px, col, text, max_w);
    }

    #[allow(clippy::too_many_arguments)]
    pub unsafe fn draw_wrapped(&mut self, x: f32, first_y: f32, line_h: f32, px: f32, col: [f32; 4], text: &str, max_w: f32, max_lines: usize) {
        if self.fonts.is_empty() || text.is_empty() || max_lines == 0 { return; }
        let space_w = self.measure(" ", px);
        let mut line = String::new();
        let mut line_w = 0.0f32;
        let mut line_idx = 0usize;

        let words: Vec<&str> = text.split_whitespace().collect();
        for (wi, word) in words.iter().enumerate() {
            let ww = self.measure(word, px);
            let add_w = if line.is_empty() { ww } else { space_w + ww };
            if !line.is_empty() && line_w + add_w > max_w {
                if line_idx + 1 >= max_lines {
                    let rest = words[wi..].join(" ");
                    let combined = format!("{line} {rest}");
                    self.draw_ellipsis(x, first_y + line_idx as f32 * line_h, px, col, &combined, max_w);
                    return;
                }
                self.draw_text(x, first_y + line_idx as f32 * line_h, px, col, &line);
                line_idx += 1;
                line.clear();
                line.push_str(word);
                line_w = ww;
            } else {
                if !line.is_empty() { line.push(' '); }
                line.push_str(word);
                line_w += add_w;
            }
        }
        if !line.is_empty() && line_idx < max_lines {
            self.draw_ellipsis(x, first_y + line_idx as f32 * line_h, px, col, &line, max_w);
        }
    }

    pub unsafe fn flush(&mut self, ctx: &GlCtx, sw: f32, sh: f32) {
        if self.verts.is_empty() || self.atlas_tex == 0 {
            self.verts.clear();
            return;
        }
        glUseProgram(ctx.txt_prog);
        glBindBuffer(GL_ARRAY_BUFFER, 0);
        glUniform2f(ctx.txt_s, sw, sh);
        glUniform1i(ctx.txt_t, 0);
        glBindTexture(GL_TEXTURE_2D, self.atlas_tex);

        let stride = std::mem::size_of::<TextVert>() as i32;
        let ptr = self.verts.as_ptr() as *const u8;
        glEnableVertexAttribArray(0);
        glVertexAttribPointer(0, 2, GL_FLOAT, 0, stride, ptr as *const c_void);
        glEnableVertexAttribArray(1);
        glVertexAttribPointer(1, 2, GL_FLOAT, 0, stride, ptr.add(8) as *const c_void);
        glEnableVertexAttribArray(2);
        glVertexAttribPointer(2, 4, GL_FLOAT, 0, stride, ptr.add(16) as *const c_void);
        glDrawArrays(GL_TRIANGLES, 0, self.verts.len() as i32);
        self.verts.clear();
        use_ui(ctx, sw, sh);
    }
}
