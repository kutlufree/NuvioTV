use std::collections::{HashMap, VecDeque};
use serde::Serialize;
use crate::font::FontEngine;
use crate::gl::*;
use crate::model::*;

#[derive(Clone, Copy, PartialEq, Eq)]
pub enum Screen {
    Home,
    Search,
    Detail,
    Streams,
    Player,
    Settings,
}

#[derive(Serialize)]
struct Cmd<'a> {
    cmd: &'a str,
    #[serde(skip_serializing_if = "Option::is_none")] id: Option<&'a str>,
    #[serde(skip_serializing_if = "Option::is_none")] item_type: Option<&'a str>,
    #[serde(skip_serializing_if = "Option::is_none")] addon_url: Option<&'a str>,
    #[serde(skip_serializing_if = "Option::is_none")] video_id: Option<&'a str>,
    #[serde(skip_serializing_if = "Option::is_none")] title: Option<&'a str>,
    #[serde(skip_serializing_if = "Option::is_none")] str_val: Option<&'a str>,
    #[serde(skip_serializing_if = "Option::is_none")] int_val: Option<i64>,
    #[serde(skip_serializing_if = "Option::is_none")] season: Option<i32>,
    #[serde(skip_serializing_if = "Option::is_none")] episode: Option<i32>,
}

impl<'a> Cmd<'a> {
    fn simple(cmd: &'a str) -> Self {
        Self { cmd, id: None, item_type: None, addon_url: None, video_id: None, title: None, str_val: None, int_val: None, season: None, episode: None }
    }
}

pub struct RenderCtx {
    pub gl: GlCtx,
    pub font: FontEngine,
    pub textures: HashMap<String, u32>,
    pub sw: f32,
    pub sh: f32,
}

impl RenderCtx {
    pub fn tex(&self, url: &str) -> u32 {
        if url.is_empty() { return 0; }
        self.textures.get(url).copied().unwrap_or(0)
    }

    pub unsafe fn rect(&self, x: f32, y: f32, w: f32, h: f32, col: [f32; 4], rad: f32) {
        quad(&self.gl, self.sw, self.sh, x, y, w, h, 0, 0.0, col, rad);
    }

    pub unsafe fn border(&self, x: f32, y: f32, w: f32, h: f32, col: [f32; 4], rad: f32, thick: bool) {
        quad(&self.gl, self.sw, self.sh, x, y, w, h, 0, if thick { 2.0 } else { 3.0 }, col, rad);
    }

    pub unsafe fn img(&self, x: f32, y: f32, w: f32, h: f32, tex: u32, alpha: f32, rad: f32) {
        if tex == 0 { return; }
        quad(&self.gl, self.sw, self.sh, x, y, w, h, tex, 1.0, [alpha, alpha, alpha, alpha], rad);
    }

    pub unsafe fn flush_text(&mut self) {
        self.font.flush(&self.gl, self.sw, self.sh);
    }
}

pub struct UiData {
    pub screen: Screen,
    pub home: HomeState,
    pub detail: DetailState,
    pub streams: StreamsState,
    pub search: SearchState,
    pub player: PlayerState,
    pub settings: SettingsState,
    pub cmds: VecDeque<String>,

    // Home state
    pub home_top: bool,
    pub home_tab: usize,    // 0=Ara, 1=Ana Sayfa, 2=Filmler, 3=Diziler, 4=Ayarlar, 5=Yenile
    pub home_filter: usize, // 0=all, 1=movie, 2=series
    pub home_row: usize,
    pub home_cols: Vec<usize>,
    pub home_pos: Vec<f32>,
    pub home_vel: Vec<f32>,
    pub home_y: f32,
    pub tab_tx: f32,

    // Search
    pub search_area: usize, // 0=bar, 1=grid
    pub search_sel: usize,
    pub search_y: f32,

    // Detail
    pub det_area: usize, // 0=buttons, 1=seasons, 2=episodes
    pub det_btn: usize,  // 0=play, 1=back
    pub det_season_sel: usize,
    pub det_ep_sel: usize,
    pub det_ep_y: f32,

    // Streams
    pub st_area: usize, // 0=chips, 1=list
    pub st_chip: usize,
    pub st_sel: usize,
    pub st_y: f32,

    // Player HUD
    pub pl_area: usize, // 0=seek, 1=btns, 2=skip
    pub pl_btn: usize,
    pub pl_dsel: usize,
    pub pl_dy: f32,
    pub pl_err_btn: usize,

    // Settings
    pub set_sel: usize,
    pub set_y: f32,

    // Rust Keyboard
    pub kb_open: bool,
    pub kb_purpose: String,
    pub kb_title: String,
    pub kb_val: String,
    pub kb_row: usize,
    pub kb_col: usize,
    pub kb_caps: bool,
    pub kb_sym: bool,

    pub dirty: bool,
}

impl Default for UiData {
    fn default() -> Self {
        Self {
            screen: Screen::Home,
            home: HomeState::default(),
            detail: DetailState::default(),
            streams: StreamsState::default(),
            search: SearchState::default(),
            player: PlayerState::default(),
            settings: SettingsState::default(),
            cmds: VecDeque::new(),
            home_top: false,
            home_tab: 1,
            home_filter: 0,
            home_row: 0,
            home_cols: Vec::new(),
            home_pos: Vec::new(),
            home_vel: Vec::new(),
            home_y: 0.0,
            tab_tx: 1.0,
            search_area: 0,
            search_sel: 0,
            search_y: 0.0,
            det_area: 0,
            det_btn: 0,
            det_season_sel: 0,
            det_ep_sel: 0,
            det_ep_y: 0.0,
            st_area: 1,
            st_chip: 0,
            st_sel: 0,
            st_y: 0.0,
            pl_area: 1,
            pl_btn: 0,
            pl_dsel: 0,
            pl_dy: 0.0,
            pl_err_btn: 0,
            set_sel: 0,
            set_y: 0.0,
            kb_open: false,
            kb_purpose: String::new(),
            kb_title: String::new(),
            kb_val: String::new(),
            kb_row: 2,
            kb_col: 0,
            kb_caps: false,
            kb_sym: false,
            dirty: true,
        }
    }
}

impl UiData {
    fn push_cmd(&mut self, c: Cmd) {
        if let Ok(j) = serde_json::to_string(&c) {
            self.cmds.push_back(j);
        }
    }

    fn visible_home_rows(&self) -> Vec<(&str, &[CardItem])> {
        let mut out = Vec::new();
        if !self.home.cw.is_empty() && self.home_filter == 0 {
            out.push(("İzlemeye Devam Et", self.home.cw.as_slice()));
        }
        for row in &self.home.rows {
            if row.items.is_empty() { continue; }
            let t = row.items[0].item_type.to_lowercase();
            let keep = match self.home_filter {
                1 => t == "movie",
                2 => t == "series" || t == "tv",
                _ => true,
            };
            if keep {
                out.push((row.title.as_str(), row.items.as_slice()));
            }
        }
        out
    }

    fn sync_home_vecs(&mut self) {
        let n = self.visible_home_rows().len();
        self.home_cols.resize(n, 0);
        self.home_pos.resize(n, 0.0);
        self.home_vel.resize(n, 0.0);
        if n > 0 && self.home_row >= n { self.home_row = n - 1; }
    }
}

pub struct App {
    pub r: RenderCtx,
    pub s: UiData,
}

impl App {
    pub fn new() -> Self {
        Self {
            r: RenderCtx {
                gl: GlCtx::default(),
                font: FontEngine::default(),
                textures: HashMap::new(),
                sw: 1920.0,
                sh: 1080.0,
            },
            s: UiData::default(),
        }
    }

    pub fn push_json(&mut self, json: &str) {
        let Ok(p) = serde_json::from_str::<RootPayload>(json) else { return };
        if let Some(sc) = p.screen {
            let next = match sc.as_str() {
                "home" => Screen::Home,
                "search" => Screen::Search,
                "detail" => Screen::Detail,
                "streams" => Screen::Streams,
                "player" => Screen::Player,
                "settings" => Screen::Settings,
                _ => self.s.screen,
            };
            if next != self.s.screen {
                self.s.screen = next;
                self.s.kb_open = false;
                match next {
                    Screen::Detail => { self.s.det_area = 0; self.s.det_btn = 0; self.s.det_ep_sel = 0; self.s.det_ep_y = 0.0; }
                    Screen::Streams => { self.s.st_area = 1; self.s.st_sel = 0; self.s.st_y = 0.0; }
                    Screen::Player => { self.s.pl_area = 1; self.s.pl_btn = 0; self.s.pl_dsel = 0; self.s.pl_dy = 0.0; self.s.pl_err_btn = 0; }
                    Screen::Settings => { self.s.set_sel = 0; self.s.set_y = 0.0; }
                    Screen::Search => { self.s.search_sel = 0; self.s.search_y = 0.0; }
                    Screen::Home => {}
                }
            }
        }
        if let Some(h) = p.home {
            self.s.home = h;
            self.s.sync_home_vecs();
        }
        if let Some(d) = p.detail {
            let si = d.seasons.iter().position(|&x| x == d.selected_season).unwrap_or(0);
            self.s.det_season_sel = si;
            if !d.episodes.is_empty() && self.s.det_ep_sel >= d.episodes.len() {
                self.s.det_ep_sel = 0;
            }
            self.s.detail = d;
        }
        if let Some(st) = p.streams {
            if !st.streams.is_empty() && self.s.st_sel >= st.streams.len() {
                self.s.st_sel = 0;
            }
            self.s.streams = st;
        }
        if let Some(se) = p.search {
            if !se.items.is_empty() && self.s.search_sel >= se.items.len() {
                self.s.search_sel = 0;
            }
            self.s.search = se;
        }
        if let Some(pl) = p.player {
            let drawer_changed = pl.drawer != self.s.player.drawer;
            self.s.player = pl;
            if drawer_changed { self.s.pl_dsel = 0; self.s.pl_dy = 0.0; }
        }
        if let Some(cfg) = p.settings {
            self.s.settings = cfg;
        }
        self.s.dirty = true;
    }

    pub fn on_key(&mut self, code: i32, action: i32, repeat: i32, unicode: i32) -> bool {
        // action: 0 = ACTION_DOWN, 1 = ACTION_UP
        if action != 0 { return false; }
        self.s.dirty = true;

        if self.s.screen == Screen::Player && self.s.player.show_controls {
            self.s.push_cmd(Cmd::simple("player_reset_hide"));
        }

        if self.s.kb_open {
            return handle_kb_key(&mut self.s, code, repeat, unicode);
        }

        let is_ok = code == 23 || code == 66 || code == 160;
        let is_back = code == 4 || code == 111;

        match self.s.screen {
            Screen::Home => handle_home_key(&mut self.s, code, is_ok, is_back),
            Screen::Search => handle_search_key(&mut self.s, code, is_ok, is_back),
            Screen::Detail => handle_detail_key(&mut self.s, code, is_ok, is_back),
            Screen::Streams => handle_streams_key(&mut self.s, code, is_ok, is_back),
            Screen::Player => handle_player_key(&mut self.s, code, repeat, is_ok, is_back),
            Screen::Settings => handle_settings_key(&mut self.s, code, is_ok, is_back),
        }
    }

    pub fn render(&mut self, dt: f32) -> bool {
        let mut anim = self.s.dirty;
        self.s.dirty = false;
        unsafe {
            let sw = self.r.sw;
            let sh = self.r.sh;
            let k = (sw / 1920.0).min(sh / 1080.0);
            let ox = (sw - 1920.0 * k) * 0.5;
            let oy = (sh - 1080.0 * k) * 0.5;

            glEnable(GL_BLEND);
            glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);

            if self.s.screen == Screen::Player {
                glClearColor(0.0, 0.0, 0.0, 0.0);
            } else {
                glClearColor(0.022, 0.030, 0.065, 1.0);
            }
            glClear(GL_COLOR_BUFFER_BIT);
            use_ui(&self.r.gl, sw, sh);

            if self.s.screen != Screen::Player {
                quad(&self.r.gl, sw, sh, 0.0, 0.0, sw, sh, 0, 8.0, [1.0; 4], 0.0);
            }

            anim |= match self.s.screen {
                Screen::Home => draw_home(&mut self.r, &mut self.s, k, ox, oy, dt),
                Screen::Search => draw_search(&mut self.r, &mut self.s, k, ox, oy, dt),
                Screen::Detail => draw_detail(&mut self.r, &mut self.s, k, ox, oy, dt),
                Screen::Streams => draw_streams(&mut self.r, &mut self.s, k, ox, oy, dt),
                Screen::Player => draw_player(&mut self.r, &mut self.s, k, ox, oy, dt),
                Screen::Settings => draw_settings(&mut self.r, &mut self.s, k, ox, oy, dt),
            };

            if self.s.kb_open {
                draw_keyboard(&mut self.r, &self.s, k, ox, oy);
            }
            self.r.flush_text();
        }
        anim
    }
}

fn spring(p: &mut f32, v: &mut f32, to: f32, dt: f32) -> bool {
    if (to - *p).abs() < 0.004 && v.abs() < 0.02 {
        *p = to; *v = 0.0; return false;
    }
    let k: f32 = 340.0;
    *v += (k * (to - *p) - 2.0 * k.sqrt() * *v) * dt;
    *p += *v * dt;
    true
}

fn ease(v: &mut f32, to: f32, dt: f32) -> bool {
    if (to - *v).abs() < 0.002 { *v = to; return false; }
    *v += (to - *v) * (1.0 - (-20.0 * dt).exp());
    true
}

fn fmt_time(ms: i64) -> String {
    if ms <= 0 { return "0:00".to_string(); }
    let s = ms / 1000;
    let h = s / 3600;
    let m = (s % 3600) / 60;
    let sec = s % 60;
    if h > 0 { format!("{h}:{m:02}:{sec:02}") } else { format!("{m}:{sec:02}") }
}

// ---------------- INPUT HANDLERS ----------------

fn open_kb(s: &mut UiData, purpose: &str, title: &str, initial: &str) {
    s.kb_open = true;
    s.kb_purpose = purpose.to_string();
    s.kb_title = title.to_string();
    s.kb_val = initial.to_string();
    s.kb_row = 2;
    s.kb_col = 0;
    s.kb_caps = false;
    s.kb_sym = false;
}

fn kb_grid(caps: bool, sym: bool) -> Vec<Vec<&'static str>> {
    let r0 = vec!["Tamam", "Yapıştır", "https://", ".json", "Sil", "Temizle", "İptal"];
    let r1 = if sym {
        vec!["!", "@", "#", "$", "%", "&", "*", "(", ")", "="]
    } else {
        vec!["1", "2", "3", "4", "5", "6", "7", "8", "9", "0"]
    };
    let r2 = if sym {
        vec!["-", "_", "/", ":", ".", ",", "?", "+", "~", "\\"]
    } else if caps {
        vec!["Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P", "Ğ", "Ü"]
    } else {
        vec!["q", "w", "e", "r", "t", "y", "u", "i", "o", "p", "ğ", "ü"]
    };
    let r3 = if sym {
        vec!["[", "]", "{", "}", "<", ">", "|", ";", "'", "\""]
    } else if caps {
        vec!["A", "S", "D", "F", "G", "H", "J", "K", "L", "Ş", "İ", "@"]
    } else {
        vec!["a", "s", "d", "f", "g", "h", "j", "k", "l", "ş", "i", "@"]
    };
    let r4 = if sym {
        vec!["abc", "123", "z", "x", "c", "v", "b", "n", "m", ".", "Boşluk", "⌫"]
    } else if caps {
        vec!["abc", "#+=", "Z", "X", "C", "V", "B", "N", "M", "Ö", "Ç", "Boşluk", "⌫"]
    } else {
        vec!["ABC", "#+=", "z", "x", "c", "v", "b", "n", "m", "ö", "ç", "Boşluk", "⌫"]
    };
    vec![r0, r1, r2, r3, r4]
}

fn handle_kb_key(s: &mut UiData, code: i32, repeat: i32, unicode: i32) -> bool {
    if code == 4 || code == 111 {
        s.kb_open = false;
        return true;
    }
    if code == 67 { // DEL
        s.kb_val.pop();
        return true;
    }
    if unicode >= 32 {
        if let Some(ch) = char::from_u32(unicode as u32) {
            s.kb_val.push(ch);
            return true;
        }
    }
    let grid = kb_grid(s.kb_caps, s.kb_sym);
    match code {
        19 => { if s.kb_row > 0 { s.kb_row -= 1; } s.kb_col = s.kb_col.min(grid[s.kb_row].len() - 1); }
        20 => { if s.kb_row + 1 < grid.len() { s.kb_row += 1; } s.kb_col = s.kb_col.min(grid[s.kb_row].len() - 1); }
        21 => { if s.kb_col > 0 { s.kb_col -= 1; } else { s.kb_col = grid[s.kb_row].len() - 1; } }
        22 => { if s.kb_col + 1 < grid[s.kb_row].len() { s.kb_col += 1; } else { s.kb_col = 0; } }
        23 | 66 | 160 if repeat == 0 => {
            let key = grid[s.kb_row][s.kb_col];
            match key {
                "Tamam" => {
                    s.kb_open = false;
                    let purpose = s.kb_purpose.clone();
                    let val = s.kb_val.trim().to_string();
                    s.push_cmd(Cmd { cmd: "kb_submit", id: Some(&purpose), str_val: Some(&val), ..Cmd::simple("kb_submit") });
                }
                "İptal" => { s.kb_open = false; }
                "Temizle" => { s.kb_val.clear(); }
                "Sil" | "⌫" => { s.kb_val.pop(); }
                "Boşluk" => { s.kb_val.push(' '); }
                "ABC" | "abc" => { s.kb_caps = !s.kb_caps; }
                "#+=" | "123" => { s.kb_sym = !s.kb_sym; }
                "Yapıştır" => { s.push_cmd(Cmd::simple("kb_paste")); }
                other => { s.kb_val.push_str(other); }
            }
        }
        _ => {}
    }
    true
}

fn handle_home_key(s: &mut UiData, code: i32, is_ok: bool, is_back: bool) -> bool {
    if is_back {
        if s.home_top { s.home_top = false; return true; }
        if s.home_row > 0 { s.home_row = 0; return true; }
        return false; // Let Activity handle exit
    }
    let row_cnt = s.visible_home_rows().len();
    let cur_row_len = s.visible_home_rows().get(s.home_row).map(|(_, items)| items.len()).unwrap_or(0);
    if s.home_top {
        match code {
            20 if row_cnt > 0 => { s.home_top = false; }
            21 => { if s.home_tab > 0 { s.home_tab -= 1; } }
            22 => { if s.home_tab < 5 { s.home_tab += 1; } }
            _ if is_ok => {
                match s.home_tab {
                    0 => { s.screen = Screen::Search; s.search_area = 0; open_kb(s, "search", "Film veya Dizi Ara", &s.search.query.clone()); }
                    1 => { s.home_filter = 0; s.home_row = 0; s.sync_home_vecs(); }
                    2 => { s.home_filter = 1; s.home_row = 0; s.sync_home_vecs(); }
                    3 => { s.home_filter = 2; s.home_row = 0; s.sync_home_vecs(); }
                    4 => { s.push_cmd(Cmd::simple("open_settings")); }
                    5 => { s.push_cmd(Cmd::simple("refresh_home")); }
                    _ => {}
                }
            }
            _ => {}
        }
        return true;
    }

    match code {
        19 => {
            if s.home_row == 0 { s.home_top = true; }
            else { s.home_row -= 1; }
        }
        20 => {
            if s.home_row + 1 < row_cnt { s.home_row += 1; }
        }
        21 => {
            if let Some(c) = s.home_cols.get_mut(s.home_row) {
                if *c > 0 { *c -= 1; }
            }
        }
        22 => {
            if let Some(c) = s.home_cols.get_mut(s.home_row) {
                if *c + 1 < cur_row_len { *c += 1; }
            }
        }
        _ if is_ok => {
            let chosen = s.visible_home_rows().get(s.home_row).and_then(|(_, items)| {
                let col = s.home_cols.get(s.home_row).copied().unwrap_or(0);
                items.get(col).cloned()
            });
            if let Some(it) = chosen {
                if it.is_cw {
                    s.push_cmd(Cmd {
                        cmd: "open_cw",
                        id: Some(&it.id),
                        item_type: Some(&it.item_type),
                        video_id: Some(&it.video_id),
                        title: Some(&it.title),
                        str_val: Some(&it.poster),
                        addon_url: Some(&it.backdrop),
                        season: if it.season > 0 { Some(it.season) } else { None },
                        episode: if it.episode > 0 { Some(it.episode) } else { None },
                        ..Cmd::simple("open_cw")
                    });
                } else {
                    s.push_cmd(Cmd {
                        cmd: "open_detail",
                        id: Some(&it.id),
                        item_type: Some(&it.item_type),
                        addon_url: Some(&it.addon_url),
                        title: Some(&it.title),
                        str_val: Some(&it.poster),
                        ..Cmd::simple("open_detail")
                    });
                }
            }
        }
        _ => return false,
    }
    true
}

fn handle_search_key(s: &mut UiData, code: i32, is_ok: bool, is_back: bool) -> bool {
    if is_back {
        s.push_cmd(Cmd::simple("back_home"));
        return true;
    }
    let n = s.search.items.len();
    match code {
        19 => {
            if s.search_area == 1 && s.search_sel >= 5 { s.search_sel -= 5; }
            else { s.search_area = 0; }
        }
        20 => {
            if s.search_area == 0 && n > 0 { s.search_area = 1; }
            else if s.search_area == 1 && s.search_sel + 5 < n { s.search_sel += 5; }
            else if s.search_area == 1 && s.search_sel / 5 < (n.saturating_sub(1)) / 5 { s.search_sel = n - 1; }
        }
        21 => { if s.search_area == 1 && s.search_sel > 0 { s.search_sel -= 1; } }
        22 => { if s.search_area == 1 && s.search_sel + 1 < n { s.search_sel += 1; } }
        _ if is_ok => {
            if s.search_area == 0 {
                let q = s.search.query.clone();
                open_kb(s, "search", "Film veya Dizi Ara", &q);
            } else if let Some(it) = s.search.items.get(s.search_sel).cloned() {
                s.push_cmd(Cmd {
                    cmd: "open_detail",
                    id: Some(&it.id),
                    item_type: Some(&it.item_type),
                    addon_url: Some(&it.addon_url),
                    title: Some(&it.title),
                    str_val: Some(&it.poster),
                    ..Cmd::simple("open_detail")
                });
            }
        }
        _ => return false,
    }
    true
}

fn handle_detail_key(s: &mut UiData, code: i32, is_ok: bool, is_back: bool) -> bool {
    if is_back {
        s.push_cmd(Cmd::simple("back"));
        return true;
    }
    let has_eps = !s.detail.episodes.is_empty();
    let has_seasons = !s.detail.seasons.is_empty();
    match code {
        19 => {
            if s.det_area == 2 && s.det_ep_sel > 0 { s.det_ep_sel -= 1; }
            else if s.det_area == 2 { s.det_area = if has_seasons { 1 } else { 0 }; }
            else if s.det_area == 1 { s.det_area = 0; }
        }
        20 => {
            if s.det_area == 0 {
                if has_seasons { s.det_area = 1; }
                else if has_eps { s.det_area = 2; }
            } else if s.det_area == 1 && has_eps {
                s.det_area = 2;
            } else if s.det_area == 2 && s.det_ep_sel + 1 < s.detail.episodes.len() {
                s.det_ep_sel += 1;
            }
        }
        21 => {
            if s.det_area == 0 && s.det_btn > 0 { s.det_btn -= 1; }
            else if s.det_area == 1 && s.det_season_sel > 0 { s.det_season_sel -= 1; }
        }
        22 => {
            if s.det_area == 0 && s.det_btn == 0 { s.det_btn = 1; }
            else if s.det_area == 1 && s.det_season_sel + 1 < s.detail.seasons.len() { s.det_season_sel += 1; }
        }
        _ if is_ok => {
            match s.det_area {
                0 => {
                    if s.det_btn == 0 { s.push_cmd(Cmd::simple("detail_play")); }
                    else { s.push_cmd(Cmd::simple("back")); }
                }
                1 => {
                    if let Some(&sn) = s.detail.seasons.get(s.det_season_sel) {
                        s.det_ep_sel = 0;
                        s.push_cmd(Cmd { cmd: "detail_season", season: Some(sn), ..Cmd::simple("detail_season") });
                    }
                }
                _ => {
                    if let Some(ep) = s.detail.episodes.get(s.det_ep_sel).cloned() {
                        s.push_cmd(Cmd {
                            cmd: "detail_play_ep",
                            video_id: Some(&ep.id),
                            title: Some(&ep.title),
                            season: Some(ep.season),
                            episode: Some(ep.episode),
                            ..Cmd::simple("detail_play_ep")
                        });
                    }
                }
            }
        }
        _ => return false,
    }
    true
}

fn handle_streams_key(s: &mut UiData, code: i32, is_ok: bool, is_back: bool) -> bool {
    if is_back {
        s.push_cmd(Cmd::simple("back"));
        return true;
    }
    match code {
        19 => {
            if s.st_area == 1 && s.st_sel > 0 { s.st_sel -= 1; }
            else if s.st_area == 1 && !s.streams.chips.is_empty() { s.st_area = 0; }
        }
        20 => {
            if s.st_area == 0 && !s.streams.streams.is_empty() { s.st_area = 1; }
            else if s.st_area == 1 && s.st_sel + 1 < s.streams.streams.len() { s.st_sel += 1; }
        }
        21 => { if s.st_area == 0 && s.st_chip > 0 { s.st_chip -= 1; } }
        22 => { if s.st_area == 0 && s.st_chip + 1 < s.streams.chips.len() { s.st_chip += 1; } }
        _ if is_ok => {
            if s.st_area == 0 {
                if let Some(ch) = s.streams.chips.get(s.st_chip).cloned() {
                    s.st_sel = 0;
                    s.push_cmd(Cmd { cmd: "stream_chip", str_val: Some(&ch.key), ..Cmd::simple("stream_chip") });
                }
            } else if !s.streams.error.is_empty() && s.streams.streams.is_empty() {
                s.push_cmd(Cmd::simple("stream_retry"));
            } else if let Some(st) = s.streams.streams.get(s.st_sel).cloned() {
                s.push_cmd(Cmd { cmd: "stream_play", int_val: Some(st.idx as i64), ..Cmd::simple("stream_play") });
            }
        }
        _ => return false,
    }
    true
}

fn player_drawer_count(p: &PlayerState) -> usize {
    match p.drawer.as_str() {
        "audio" => p.audio_tracks.len() + 2,
        "subtitle" => 3 + p.sub_tracks.len() + p.addon_subs.len(),
        "sources" => p.sources.len().max(1),
        "info" => p.info.len(),
        _ => 0,
    }
}

fn handle_player_key(s: &mut UiData, code: i32, repeat: i32, is_ok: bool, is_back: bool) -> bool {
    // Global media keys
    match code {
        85 => { s.push_cmd(Cmd::simple("pl_play_pause")); return true; }
        126 => { s.push_cmd(Cmd::simple("pl_play")); return true; }
        127 => { s.push_cmd(Cmd::simple("pl_pause")); return true; }
        90 => { s.push_cmd(Cmd { cmd: "pl_seek_by", int_val: Some(15_000), ..Cmd::simple("pl_seek_by") }); return true; }
        89 => { s.push_cmd(Cmd { cmd: "pl_seek_by", int_val: Some(-15_000), ..Cmd::simple("pl_seek_by") }); return true; }
        _ => {}
    }

    if !s.player.error.is_empty() {
        if is_back { s.push_cmd(Cmd::simple("pl_exit")); return true; }
        let max_b = if s.player.can_switch_mpv { 1 } else { 0 };
        match code {
            21 => { if s.pl_err_btn > 0 { s.pl_err_btn -= 1; } }
            22 => { if s.pl_err_btn < max_b { s.pl_err_btn += 1; } }
            _ if is_ok && repeat == 0 => {
                if s.player.can_switch_mpv && s.pl_err_btn == 0 {
                    s.push_cmd(Cmd::simple("pl_switch_mpv"));
                } else {
                    s.push_cmd(Cmd::simple("pl_exit"));
                }
            }
            _ => {}
        }
        return true;
    }

    if !s.player.drawer.is_empty() {
        if is_back { s.push_cmd(Cmd::simple("pl_close_drawer")); return true; }
        let cnt = player_drawer_count(&s.player);
        match code {
            19 => { if s.pl_dsel > 0 { s.pl_dsel -= 1; } }
            20 => { if s.pl_dsel + 1 < cnt { s.pl_dsel += 1; } }
            21 => {
                if s.player.drawer == "audio" && s.pl_dsel == s.player.audio_tracks.len() {
                    s.push_cmd(Cmd { cmd: "pl_audio_delay", int_val: Some(-50), ..Cmd::simple("pl_audio_delay") });
                } else if s.player.drawer == "subtitle" {
                    if s.pl_dsel == 1 { s.push_cmd(Cmd { cmd: "pl_sub_size", int_val: Some(-10), ..Cmd::simple("pl_sub_size") }); }
                    else if s.pl_dsel == 2 { s.push_cmd(Cmd { cmd: "pl_sub_delay", int_val: Some(-250), ..Cmd::simple("pl_sub_delay") }); }
                }
            }
            22 => {
                if s.player.drawer == "audio" && s.pl_dsel == s.player.audio_tracks.len() {
                    s.push_cmd(Cmd { cmd: "pl_audio_delay", int_val: Some(50), ..Cmd::simple("pl_audio_delay") });
                } else if s.player.drawer == "subtitle" {
                    if s.pl_dsel == 1 { s.push_cmd(Cmd { cmd: "pl_sub_size", int_val: Some(10), ..Cmd::simple("pl_sub_size") }); }
                    else if s.pl_dsel == 2 { s.push_cmd(Cmd { cmd: "pl_sub_delay", int_val: Some(250), ..Cmd::simple("pl_sub_delay") }); }
                }
            }
            _ if is_ok && repeat == 0 => {
                let d = s.player.drawer.clone();
                let idx = s.pl_dsel;
                match d.as_str() {
                    "audio" => {
                        let n = s.player.audio_tracks.len();
                        if idx < n {
                            let tid = s.player.audio_tracks[idx].idx;
                            s.push_cmd(Cmd { cmd: "pl_select_audio", int_val: Some(tid as i64), ..Cmd::simple("pl_select_audio") });
                        } else if idx == n {
                            s.push_cmd(Cmd { cmd: "pl_audio_delay", int_val: Some(0), ..Cmd::simple("pl_audio_delay") });
                        } else {
                            s.push_cmd(Cmd::simple("pl_night_mode"));
                        }
                    }
                    "subtitle" => {
                        let n_int = s.player.sub_tracks.len();
                        if idx == 0 { s.push_cmd(Cmd::simple("pl_sub_off")); }
                        else if idx == 1 { s.push_cmd(Cmd { cmd: "pl_sub_size", int_val: Some(10), ..Cmd::simple("pl_sub_size") }); }
                        else if idx == 2 { s.push_cmd(Cmd { cmd: "pl_sub_delay", int_val: Some(0), ..Cmd::simple("pl_sub_delay") }); }
                        else if idx - 3 < n_int {
                            let tid = s.player.sub_tracks[idx - 3].idx;
                            s.push_cmd(Cmd { cmd: "pl_select_sub", int_val: Some(tid as i64), ..Cmd::simple("pl_select_sub") });
                        } else {
                            let ai = idx - 3 - n_int;
                            if let Some(sub) = s.player.addon_subs.get(ai).cloned() {
                                s.push_cmd(Cmd { cmd: "pl_select_addon_sub", str_val: Some(&sub.addon_id), ..Cmd::simple("pl_select_addon_sub") });
                            }
                        }
                    }
                    "sources" => {
                        if let Some(st) = s.player.sources.get(idx).cloned() {
                            s.push_cmd(Cmd { cmd: "pl_select_source", int_val: Some(st.idx as i64), ..Cmd::simple("pl_select_source") });
                        }
                    }
                    _ => {}
                }
            }
            _ => {}
        }
        return true;
    }

    if is_back {
        if !s.player.skip_label.is_empty() && !s.player.show_controls {
            s.push_cmd(Cmd::simple("pl_dismiss_skip"));
        } else if s.player.show_controls {
            s.push_cmd(Cmd::simple("pl_hide_controls"));
        } else {
            s.push_cmd(Cmd::simple("pl_exit"));
        }
        return true;
    }

    if s.player.loading {
        return true;
    }

    if !s.player.show_controls {
        match code {
            19 | 20 => { s.push_cmd(Cmd::simple("pl_show_controls")); }
            21 => {
                let delta = if repeat > 5 { -30_000 } else { -10_000 };
                s.push_cmd(Cmd { cmd: "pl_seek_by", int_val: Some(delta), ..Cmd::simple("pl_seek_by") });
            }
            22 => {
                let delta = if repeat > 5 { 30_000 } else { 10_000 };
                s.push_cmd(Cmd { cmd: "pl_seek_by", int_val: Some(delta), ..Cmd::simple("pl_seek_by") });
            }
            _ if is_ok && repeat == 0 => {
                if !s.player.skip_label.is_empty() { s.push_cmd(Cmd::simple("pl_skip_intro")); }
                else { s.push_cmd(Cmd::simple("pl_play_pause")); }
            }
            _ => {}
        }
        return true;
    }

    // Controls visible
    let has_skip = !s.player.skip_label.is_empty();
    let btn_cnt = 9usize; // Play, Next, Sub, Audio, Sources, Speed, Aspect, Engine, Info
    match code {
        19 => {
            if s.pl_area == 1 && !s.player.is_live { s.pl_area = 0; }
            else if s.pl_area == 0 && has_skip { s.pl_area = 2; }
            else if s.pl_area == 1 && has_skip { s.pl_area = 2; }
        }
        20 => {
            if s.pl_area == 2 { s.pl_area = if !s.player.is_live { 0 } else { 1 }; }
            else if s.pl_area == 0 { s.pl_area = 1; }
            else { s.push_cmd(Cmd::simple("pl_hide_controls")); }
        }
        21 => {
            if s.pl_area == 0 {
                let delta = if repeat > 5 { -30_000 } else { -10_000 };
                s.push_cmd(Cmd { cmd: "pl_seek_by", int_val: Some(delta), ..Cmd::simple("pl_seek_by") });
            } else if s.pl_area == 1 && s.pl_btn > 0 {
                s.pl_btn -= 1;
            }
        }
        22 => {
            if s.pl_area == 0 {
                let delta = if repeat > 5 { 30_000 } else { 10_000 };
                s.push_cmd(Cmd { cmd: "pl_seek_by", int_val: Some(delta), ..Cmd::simple("pl_seek_by") });
            } else if s.pl_area == 1 && s.pl_btn + 1 < btn_cnt {
                s.pl_btn += 1;
            }
        }
        _ if is_ok && repeat == 0 => {
            if s.pl_area == 2 { s.push_cmd(Cmd::simple("pl_skip_intro")); }
            else if s.pl_area == 0 { s.push_cmd(Cmd::simple("pl_play_pause")); }
            else {
                let cmd = match s.pl_btn {
                    0 => "pl_play_pause",
                    1 => "pl_next_ep",
                    2 => "pl_open_sub",
                    3 => "pl_open_audio",
                    4 => "pl_open_sources",
                    5 => "pl_cycle_speed",
                    6 => "pl_toggle_aspect",
                    7 => "pl_switch_engine",
                    _ => "pl_open_info",
                };
                s.push_cmd(Cmd::simple(cmd));
            }
        }
        _ => {}
    }
    true
}

fn settings_rows(st: &SettingsState) -> Vec<(String, String, String, String)> {
    // (section, title, value, action_id)
    let mut out = vec![
        ("DEBRID".into(), "Debrid Hizmeti".into(), if st.debrid_enabled { "Açık".into() } else { "Kapalı".into() }, "set_debrid_toggle".into()),
        ("DEBRID".into(), "Tercih Edilen Sağlayıcı".into(), if st.debrid_provider.is_empty() { "Otomatik".into() } else { st.debrid_provider.clone() }, "set_debrid_provider".into()),
        ("DEBRID".into(), "Real-Debrid API Anahtarı".into(), if st.rd_key_set { "Kayıtlı (Değiştir)".into() } else { "Ayarla".into() }, "set_rd_key".into()),
        ("DEBRID".into(), "TorBox API Anahtarı".into(), if st.tb_key_set { "Kayıtlı (Değiştir)".into() } else { "Ayarla".into() }, "set_tb_key".into()),
        ("DEBRID".into(), "Premiumize API Anahtarı".into(), if st.pm_key_set { "Kayıtlı (Değiştir)".into() } else { "Ayarla".into() }, "set_pm_key".into()),
        ("OYNATICI & DOLBY VISION".into(), "Dahili Oynatıcı Motoru".into(), st.engine.clone(), "set_engine".into()),
        ("OYNATICI & DOLBY VISION".into(), "Kare Hızı Eşleştirme (AFR)".into(), st.afr_mode.clone(), "set_afr".into()),
        ("OYNATICI & DOLBY VISION".into(), "DV5 -> DV8.1 Dönüştür".into(), if st.dv5_to_81 { "Açık".into() } else { "Kapalı".into() }, "set_dv5".into()),
        ("OYNATICI & DOLBY VISION".into(), "DV7 İşleme Modu".into(), st.dv7_mode.clone(), "set_dv7".into()),
        ("OYNATICI & DOLBY VISION".into(), "HDR10+ SEI Temizle".into(), if st.strip_hdr10_plus { "Açık".into() } else { "Kapalı".into() }, "set_hdr10p".into()),
        ("SES & ALTYAZI".into(), "Ses Dekoder Önceliği".into(), match st.decoder_priority { 0 => "Cihaz", 2 => "FFmpeg", _ => "Otomatik" }.into(), "set_dec_prio".into()),
        ("SES & ALTYAZI".into(), "Surround -> Stereo Downmix".into(), if st.downmix { "Açık".into() } else { "Kapalı".into() }, "set_downmix".into()),
        ("SES & ALTYAZI".into(), "Tercih Edilen Ses Dili".into(), st.audio_lang.to_uppercase(), "set_aud_lang".into()),
        ("SES & ALTYAZI".into(), "Tercih Edilen Altyazı Dili".into(), st.sub_lang.to_uppercase(), "set_sub_lang".into()),
        ("SES & ALTYAZI".into(), "Altyazı Boyutu".into(), format!("%{}", st.sub_size), "set_sub_size".into()),
        ("SES & ALTYAZI".into(), "Libass (ASS/SSA Motoru)".into(), if st.use_libass { "Açık".into() } else { "Kapalı".into() }, "set_libass".into()),
        ("EKLENTİLER (ADDONS)".into(), "Manifest URL ile Eklenti Ekle".into(), "+ Ekle".into(), "set_add_addon".into()),
    ];
    for a in &st.addons {
        out.push((
            "KURULU EKLENTİLER".into(),
            a.name.clone(),
            format!("v{} · {} (Kaldır)", a.version, if a.enabled { "Açık" } else { "Kapalı" }),
            format!("rm_addon:{}", a.url),
        ));
    }
    out
}

fn handle_settings_key(s: &mut UiData, code: i32, is_ok: bool, is_back: bool) -> bool {
    if is_back { s.push_cmd(Cmd::simple("back")); return true; }
    let rows = settings_rows(&s.settings);
    match code {
        19 => { if s.set_sel > 0 { s.set_sel -= 1; } }
        20 => { if s.set_sel + 1 < rows.len() { s.set_sel += 1; } }
        _ if is_ok => {
            if let Some((_, _, _, act)) = rows.get(s.set_sel) {
                match act.as_str() {
                    "set_rd_key" => open_kb(s, "rd_key", "Real-Debrid API Key", ""),
                    "set_tb_key" => open_kb(s, "tb_key", "TorBox API Key", ""),
                    "set_pm_key" => open_kb(s, "pm_key", "Premiumize API Key", ""),
                    "set_add_addon" => open_kb(s, "addon_url", "Eklenti Manifest URL", "https://"),
                    other if other.starts_with("rm_addon:") => {
                        let url = &other["rm_addon:".len()..];
                        s.push_cmd(Cmd { cmd: "set_rm_addon", str_val: Some(url), ..Cmd::simple("set_rm_addon") });
                    }
                    other => s.push_cmd(Cmd::simple(other)),
                }
            }
        }
        _ => return false,
    }
    true
}

// ---------------- RENDERERS (60 FPS, ZERO BITMAP TEXT) ----------------

unsafe fn draw_home(r: &mut RenderCtx, s: &mut UiData, k: f32, ox: f32, oy: f32, dt: f32) -> bool {
    let mut anim = false;
    let (sw, sh) = (r.sw, r.sh);
    let rows_data: Vec<(String, Vec<CardItem>)> = s.visible_home_rows().into_iter().map(|(t, items)| (t.to_string(), items.to_vec())).collect();
    let row_cnt = rows_data.len();

    // Active focused item backdrop (top hero preview)
    let active_item = rows_data.get(s.home_row).and_then(|(_, items)| {
        let col = s.home_cols.get(s.home_row).copied().unwrap_or(0);
        items.get(col)
    });

    if let Some(item) = active_item {
        let bg_url = if !item.backdrop.is_empty() { &item.backdrop } else { &item.poster };
        let btex = r.tex(bg_url);
        if btex != 0 {
            r.img(ox + 480.0 * k, oy, 1440.0 * k, 640.0 * k, btex, 0.92, 0.0);
        }
        quad(&r.gl, r.sw, r.sh, ox + 460.0 * k, oy, 1460.0 * k, 650.0 * k, 0, 5.0, [0.024, 0.032, 0.068, 0.96], 0.0);

        let lx = ox + 76.0 * k;
        r.font.draw_ellipsis(lx, oy + 200.0 * k, 52.0 * k, [1.0, 1.0, 1.0, 1.0], &item.title, 860.0 * k);
        if !item.info.is_empty() {
            r.font.draw_ellipsis(lx, oy + 248.0 * k, 24.0 * k, [0.58, 0.78, 0.98, 0.95], &item.info, 860.0 * k);
        }
        if !item.desc.is_empty() {
            r.font.draw_wrapped(lx, oy + 292.0 * k, 32.0 * k, 23.0 * k, [0.84, 0.87, 0.94, 0.92], &item.desc, 820.0 * k, 3);
        }
    } else if s.home.loading {
        r.font.draw_text(ox + 76.0 * k, oy + 240.0 * k, 34.0 * k, [0.8, 0.85, 0.95, 0.9], "Kataloglar ve Debrid hazırlanıyor…");
    } else {
        r.font.draw_text(ox + 76.0 * k, oy + 240.0 * k, 34.0 * k, [0.8, 0.85, 0.95, 0.9], "İçerik bulunamadı. Ayarlardan eklenti ekleyebilirsiniz.");
    }

    // Top Navigation Bar
    let tabs = ["Ara", "Ana Sayfa", "Filmler", "Diziler", "Ayarlar", "Yenile"];
    let tab_x0 = ox + 76.0 * k;
    let mut tx = tab_x0;
    let mut centers = [0.0f32; 6];
    let mut widths = [0.0f32; 6];
    for (i, &lbl) in tabs.iter().enumerate() {
        let tw = r.font.measure(lbl, 24.0 * k) + 42.0 * k;
        widths[i] = tw;
        centers[i] = tx + tw * 0.5;
        tx += tw + 10.0 * k;
    }
    let bar_w = (tx - tab_x0) + 12.0 * k;
    r.rect(tab_x0 - 8.0 * k, oy + 28.0 * k, bar_w, 58.0 * k, [0.06, 0.09, 0.19, 0.84], 29.0 * k);

    let hi_t = if s.home_top { s.home_tab } else { s.home_filter + 1 };
    anim |= ease(&mut s.tab_tx, hi_t as f32, dt);
    let ta = (s.tab_tx.floor() as usize).min(5);
    let tb = (ta + 1).min(5);
    let tf = (s.tab_tx - ta as f32).clamp(0.0, 1.0);
    let hcx = centers[ta] + (centers[tb] - centers[ta]) * tf;
    let hcw = widths[ta] + (widths[tb] - widths[ta]) * tf;
    let pill_col = if s.home_top { [0.95, 0.95, 0.98, 1.0] } else { [0.22, 0.42, 0.85, 0.55] };
    r.rect(hcx - hcw * 0.5, oy + 34.0 * k, hcw, 46.0 * k, pill_col, 23.0 * k);

    for (i, &lbl) in tabs.iter().enumerate() {
        let on = s.home_top && i == s.home_tab;
        let tcol = if on { [0.05, 0.07, 0.14, 1.0] } else { [0.95, 0.97, 1.0, 0.95] };
        r.font.draw_centered(centers[i], oy + 65.0 * k, 24.0 * k, tcol, lbl, widths[i] - 12.0 * k);
    }

    if !s.home.profile_name.is_empty() {
        let ptxt = format!("Profil: {}", s.home.profile_name);
        let pw = r.font.measure(&ptxt, 22.0 * k);
        r.font.draw_text(ox + 1844.0 * k - pw, oy + 64.0 * k, 22.0 * k, [0.75, 0.82, 0.96, 0.9], &ptxt);
    }

    r.flush_text();

    // Rows Area (clipped below hero)
    let area_y = oy + 410.0 * k;
    let row_h = 396.0 * k;
    let target_scroll = (s.home_row as f32) * row_h;
    anim |= ease(&mut s.home_y, target_scroll, dt);

    let (pw, ph, sp) = (212.0 * k, 314.0 * k, 20.0 * k);
    let x0 = ox + 76.0 * k;

    glEnable(GL_SCISSOR_TEST);
    glScissor(0, 0, sw as i32, (sh - area_y + 10.0 * k).max(0.0) as i32);

    for i in 0..row_cnt {
        let col = s.home_cols.get(i).copied().unwrap_or(0) as f32;
        if let (Some(p), Some(v)) = (s.home_pos.get_mut(i), s.home_vel.get_mut(i)) {
            anim |= spring(p, v, col, dt);
        }
        let ry = area_y + (i as f32) * row_h - s.home_y;
        if ry + row_h < area_y - 40.0 * k || ry > sh { continue; }

        let active_row = !s.home_top && i == s.home_row;
        let tcol = if active_row { [1.0, 1.0, 1.0, 1.0] } else { [0.72, 0.78, 0.90, 0.75] };
        r.font.draw_ellipsis(x0, ry + 32.0 * k, 26.0 * k, tcol, &rows_data[i].0, 900.0 * k);

        let cy = ry + 48.0 * k;
        let pos = s.home_pos.get(i).copied().unwrap_or(0.0);
        let focus_col = s.home_cols.get(i).copied().unwrap_or(0);
        let items = &rows_data[i].1;

        for (j, item) in items.iter().enumerate() {
            let d = j as f32 - pos;
            let cx = x0 + d * (pw + sp);
            if cx + pw < 0.0 || cx > sw { continue; }
            let on = active_row && j == focus_col;
            let scale = if on { 1.06 } else { 1.0 };
            let cw = pw * scale;
            let ch = ph * scale;
            let dx = cx - (cw - pw) * 0.5;
            let dy = cy - (ch - ph) * 0.5;

            r.rect(dx, dy, cw, ch, [0.08, 0.11, 0.22, 0.94], 16.0 * k);
            let ptex = r.tex(&item.poster);
            if ptex != 0 {
                r.img(dx, dy, cw, ch, ptex, 1.0, 16.0 * k);
            } else {
                r.font.draw_wrapped(dx + 14.0 * k, dy + ch * 0.45, 24.0 * k, 20.0 * k, [0.85, 0.90, 1.0, 0.9], &item.title, cw - 28.0 * k, 3);
            }
            if !item.badge.is_empty() {
                let bw = (r.font.measure(&item.badge, 17.0 * k) + 18.0 * k).min(cw - 16.0 * k);
                r.rect(dx + cw - bw - 8.0 * k, dy + 8.0 * k, bw, 28.0 * k, [0.04, 0.06, 0.14, 0.85], 8.0 * k);
                r.font.draw_ellipsis(dx + cw - bw + 1.0 * k, dy + 28.0 * k, 17.0 * k, [1.0, 1.0, 1.0, 1.0], &item.badge, bw - 12.0 * k);
            }
            if item.prog > 0.01 {
                r.rect(dx + 10.0 * k, dy + ch - 12.0 * k, cw - 20.0 * k, 5.0 * k, [1.0, 1.0, 1.0, 0.25], 2.5 * k);
                r.rect(dx + 10.0 * k, dy + ch - 12.0 * k, (cw - 20.0 * k) * item.prog.clamp(0.0, 1.0), 5.0 * k, [0.35, 0.65, 1.0, 1.0], 2.5 * k);
            }
            if on {
                r.border(dx, dy, cw, ch, [1.0, 1.0, 1.0, 1.0], 16.0 * k, true);
            }
        }
    }
    r.flush_text();
    glDisable(GL_SCISSOR_TEST);
    anim
}

unsafe fn draw_search(r: &mut RenderCtx, s: &mut UiData, k: f32, ox: f32, oy: f32, dt: f32) -> bool {
    let mut anim = false;
    let bar_on = s.search_area == 0;
    r.rect(ox + 90.0 * k, oy + 44.0 * k, 1740.0 * k, 74.0 * k, [0.08, 0.12, 0.25, 0.9], 37.0 * k);
    if bar_on { r.border(ox + 90.0 * k, oy + 44.0 * k, 1740.0 * k, 74.0 * k, [1.0, 1.0, 1.0, 1.0], 37.0 * k, true); }
    let qtxt = if s.search.query.is_empty() { "Aramak için OK basın (Rust Klavye açılır)…" } else { &s.search.query };
    let qcol = if s.search.query.is_empty() { [0.62, 0.68, 0.82, 0.9] } else { [1.0, 1.0, 1.0, 1.0] };
    r.font.draw_ellipsis(ox + 132.0 * k, oy + 90.0 * k, 28.0 * k, qcol, qtxt, 1640.0 * k);
    r.flush_text();

    if s.search.loading {
        r.font.draw_text(ox + 100.0 * k, oy + 200.0 * k, 30.0 * k, [0.8, 0.88, 1.0, 0.9], "Aranıyor…");
        return anim;
    }
    if s.search.items.is_empty() {
        r.font.draw_text(ox + 100.0 * k, oy + 200.0 * k, 28.0 * k, [0.7, 0.76, 0.9, 0.85], "Sonuç yok. Yukarıdaki kutudan film veya dizi arayın.");
        return anim;
    }

    let row_idx = s.search_sel / 5;
    let target_y = (row_idx.saturating_sub(1) as f32) * 390.0 * k;
    anim |= ease(&mut s.search_y, target_y, dt);

    let (cw, ch, gx, gy) = (316.0 * k, 360.0 * k, 36.0 * k, 30.0 * k);
    glEnable(GL_SCISSOR_TEST);
    glScissor(0, 0, r.sw as i32, (r.sh - (oy + 140.0 * k)).max(0.0) as i32);
    for (i, item) in s.search.items.iter().enumerate() {
        let col = i % 5;
        let row = i / 5;
        let x = ox + 90.0 * k + col as f32 * (cw + gx);
        let y = oy + 150.0 * k + row as f32 * (ch + gy) - s.search_y;
        if y + ch < oy + 130.0 * k || y > r.sh { continue; }
        r.rect(x, y, cw, ch, [0.08, 0.11, 0.22, 0.92], 16.0 * k);
        let ptex = r.tex(&item.poster);
        if ptex != 0 { r.img(x, y, cw, ch - 52.0 * k, ptex, 1.0, 16.0 * k); }
        r.font.draw_ellipsis(x + 14.0 * k, y + ch - 18.0 * k, 21.0 * k, [1.0, 1.0, 1.0, 0.95], &item.title, cw - 28.0 * k);
        if s.search_area == 1 && i == s.search_sel {
            r.border(x, y, cw, ch, [1.0, 1.0, 1.0, 1.0], 16.0 * k, true);
        }
    }
    r.flush_text();
    glDisable(GL_SCISSOR_TEST);
    anim
}

unsafe fn draw_detail(r: &mut RenderCtx, s: &mut UiData, k: f32, ox: f32, oy: f32, dt: f32) -> bool {
    let mut anim = false;
    let d = &s.detail;
    let bg_url = if !d.backdrop.is_empty() { &d.backdrop } else { &d.poster };
    let btex = r.tex(bg_url);
    if btex != 0 { r.img(ox + 320.0 * k, oy, 1600.0 * k, 1080.0 * k, btex, 0.9, 0.0); }
    quad(&r.gl, r.sw, r.sh, 0.0, 0.0, r.sw, r.sh, 0, 5.0, [0.02, 0.028, 0.065, 0.94], 0.0);

    let lx = ox + 90.0 * k;
    if d.loading {
        r.font.draw_text(lx, oy + 200.0 * k, 38.0 * k, [1.0, 1.0, 1.0, 0.95], "Detaylar yükleniyor…");
        return anim;
    }
    if !d.error.is_empty() {
        r.font.draw_text(lx, oy + 200.0 * k, 32.0 * k, [1.0, 0.45, 0.45, 1.0], &d.error);
        return anim;
    }

    r.font.draw_ellipsis(lx, oy + 148.0 * k, 54.0 * k, [1.0, 1.0, 1.0, 1.0], &d.title, 960.0 * k);
    let meta = [&d.rating, &d.year, &d.runtime, &d.genres].iter().filter(|x| !x.is_empty()).map(|x| x.as_str()).collect::<Vec<_>>().join("   ·   ");
    if !meta.is_empty() {
        r.font.draw_ellipsis(lx, oy + 198.0 * k, 25.0 * k, [0.55, 0.85, 0.72, 0.98], &meta, 960.0 * k);
    }
    if !d.desc.is_empty() {
        r.font.draw_wrapped(lx, oy + 250.0 * k, 34.0 * k, 24.0 * k, [0.88, 0.91, 0.97, 0.94], &d.desc, 880.0 * k, 4);
    }

    // Play / Back buttons
    let play_lbl = if d.play_label.is_empty() { "▶   Kaynakları Aç" } else { &d.play_label };
    let b0_on = s.det_area == 0 && s.det_btn == 0;
    let b1_on = s.det_area == 0 && s.det_btn == 1;
    let bw0 = (r.font.measure(play_lbl, 26.0 * k) + 72.0 * k).max(260.0 * k);
    r.rect(lx, oy + 412.0 * k, bw0, 64.0 * k, if b0_on { [0.96, 0.96, 1.0, 1.0] } else { [0.14, 0.19, 0.36, 0.88] }, 32.0 * k);
    r.font.draw_centered(lx + bw0 * 0.5, oy + 453.0 * k, 26.0 * k, if b0_on { [0.05, 0.07, 0.14, 1.0] } else { [1.0, 1.0, 1.0, 1.0] }, play_lbl, bw0 - 24.0 * k);

    let bx1 = lx + bw0 + 20.0 * k;
    r.rect(bx1, oy + 412.0 * k, 180.0 * k, 64.0 * k, if b1_on { [0.96, 0.96, 1.0, 1.0] } else { [0.14, 0.19, 0.36, 0.88] }, 32.0 * k);
    r.font.draw_centered(bx1 + 90.0 * k, oy + 453.0 * k, 25.0 * k, if b1_on { [0.05, 0.07, 0.14, 1.0] } else { [1.0, 1.0, 1.0, 1.0] }, "Geri", 160.0 * k);

    // Seasons
    if !d.seasons.is_empty() {
        let mut sx = lx;
        let first_s = s.det_season_sel.saturating_sub(4);
        for (idx, &sn) in d.seasons.iter().enumerate().skip(first_s).take(8) {
            let lbl = if sn == 0 { "Özel".to_string() } else { format!("Sezon {sn}") };
            let sw_b = r.font.measure(&lbl, 22.0 * k) + 38.0 * k;
            let foc = s.det_area == 1 && idx == s.det_season_sel;
            let act = sn == d.selected_season;
            let bg = if foc { [0.96, 0.96, 1.0, 1.0] } else if act { [0.22, 0.38, 0.78, 0.9] } else { [0.10, 0.14, 0.28, 0.8] };
            r.rect(sx, oy + 506.0 * k, sw_b, 48.0 * k, bg, 24.0 * k);
            r.font.draw_centered(sx + sw_b * 0.5, oy + 538.0 * k, 22.0 * k, if foc { [0.05, 0.07, 0.14, 1.0] } else { [1.0, 1.0, 1.0, 1.0] }, &lbl, sw_b - 16.0 * k);
            sx += sw_b + 12.0 * k;
        }
    }
    r.flush_text();

    // Episodes
    if !d.episodes.is_empty() {
        let ep_top = oy + 576.0 * k;
        let step = 114.0 * k;
        let target_y = (s.det_ep_sel.saturating_sub(1) as f32) * step;
        anim |= ease(&mut s.det_ep_y, target_y, dt);
        glEnable(GL_SCISSOR_TEST);
        glScissor(0, 0, r.sw as i32, (r.sh - ep_top).max(0.0) as i32);
        for (i, ep) in d.episodes.iter().enumerate() {
            let y = ep_top + i as f32 * step - s.det_ep_y;
            if y + 100.0 * k < ep_top || y > r.sh { continue; }
            let foc = s.det_area == 2 && i == s.det_ep_sel;
            r.rect(lx, y, 1080.0 * k, 100.0 * k, if foc { [0.16, 0.22, 0.42, 0.95] } else { [0.07, 0.10, 0.21, 0.82] }, 16.0 * k);
            let ttex = r.tex(&ep.thumb);
            if ttex != 0 { r.img(lx + 10.0 * k, y + 10.0 * k, 144.0 * k, 80.0 * k, ttex, 1.0, 10.0 * k); }
            let tx = if ttex != 0 { lx + 172.0 * k } else { lx + 24.0 * k };
            let et = format!("{}. {}", ep.episode, ep.title);
            r.font.draw_ellipsis(tx, y + 42.0 * k, 25.0 * k, [1.0, 1.0, 1.0, 1.0], &et, 860.0 * k);
            if !ep.desc.is_empty() {
                r.font.draw_ellipsis(tx, y + 74.0 * k, 19.0 * k, [0.74, 0.80, 0.92, 0.88], &ep.desc, 860.0 * k);
            }
            if ep.watched {
                r.font.draw_text(lx + 1030.0 * k, y + 58.0 * k, 26.0 * k, [0.3, 0.9, 0.55, 1.0], "✓");
            } else if ep.prog > 0.02 {
                r.rect(tx, y + 86.0 * k, 720.0 * k * ep.prog.clamp(0.0, 1.0), 4.0 * k, [0.35, 0.65, 1.0, 1.0], 2.0 * k);
            }
            if foc { r.border(lx, y, 1080.0 * k, 100.0 * k, [1.0, 1.0, 1.0, 1.0], 16.0 * k, true); }
        }
        r.flush_text();
        glDisable(GL_SCISSOR_TEST);
    }
    anim
}

unsafe fn draw_streams(r: &mut RenderCtx, s: &mut UiData, k: f32, ox: f32, oy: f32, dt: f32) -> bool {
    let mut anim = false;
    let st = &s.streams;
    let btex = r.tex(&st.backdrop);
    if btex != 0 { r.img(ox, oy, 1920.0 * k, 1080.0 * k, btex, 0.65, 0.0); }
    quad(&r.gl, r.sw, r.sh, 0.0, 0.0, r.sw, r.sh, 0, 5.0, [0.02, 0.028, 0.075, 0.94], 0.0);

    // Left Info
    r.font.draw_wrapped(ox + 70.0 * k, oy + 220.0 * k, 56.0 * k, 46.0 * k, [1.0, 1.0, 1.0, 1.0], &st.title, 620.0 * k, 2);
    if !st.subtitle.is_empty() {
        r.font.draw_wrapped(ox + 70.0 * k, oy + 350.0 * k, 34.0 * k, 26.0 * k, [0.76, 0.82, 0.95, 0.95], &st.subtitle, 620.0 * k, 2);
    }
    if st.resolving {
        r.rect(ox + 70.0 * k, oy + 460.0 * k, 560.0 * k, 72.0 * k, [0.16, 0.34, 0.72, 0.92], 18.0 * k);
        let msg = if st.resolving_msg.is_empty() { "Debrid / Akış hazırlanıyor…" } else { &st.resolving_msg };
        r.font.draw_ellipsis(ox + 94.0 * k, oy + 505.0 * k, 24.0 * k, [1.0, 1.0, 1.0, 1.0], msg, 512.0 * k);
    }

    // Right Panel
    let (px, py, pw, ph) = (ox + 740.0 * k, oy + 48.0 * k, 1110.0 * k, 984.0 * k);
    r.rect(px, py, pw, ph, [0.05, 0.075, 0.165, 0.88], 24.0 * k);
    r.border(px, py, pw, ph, [1.0, 1.0, 1.0, 0.14], 24.0 * k, false);

    // Chips
    let mut cx = px + 26.0 * k;
    let first_c = s.st_chip.saturating_sub(3);
    for (idx, ch) in st.chips.iter().enumerate().skip(first_c).take(7) {
        let cw = (r.font.measure(&ch.label, 21.0 * k) + 38.0 * k).min(210.0 * k);
        if cx + cw > px + pw - 24.0 * k { break; }
        let foc = s.st_area == 0 && idx == s.st_chip;
        let act = ch.key == st.selected_filter;
        let bg = if foc { [0.96, 0.96, 1.0, 1.0] } else if act { [0.22, 0.38, 0.78, 0.92] } else { [0.11, 0.15, 0.29, 0.85] };
        r.rect(cx, py + 24.0 * k, cw, 48.0 * k, bg, 24.0 * k);
        r.font.draw_centered(cx + cw * 0.5, py + 55.0 * k, 21.0 * k, if foc { [0.05, 0.07, 0.14, 1.0] } else { [1.0, 1.0, 1.0, 1.0] }, &ch.label, cw - 16.0 * k);
        if ch.status > 0 {
            let dcol = match ch.status { 1 => [0.29, 0.87, 0.50, 1.0], 2 => [0.98, 0.75, 0.14, 1.0], _ => [0.94, 0.27, 0.27, 1.0] };
            r.rect(cx + cw - 16.0 * k, py + 32.0 * k, 8.0 * k, 8.0 * k, dcol, 4.0 * k);
        }
        cx += cw + 10.0 * k;
    }
    r.flush_text();

    if st.streams.is_empty() {
        let msg = if st.loading { "Kaynaklar aranıyor…" } else if !st.error.is_empty() { &st.error } else { "Kaynak bulunamadı (Tekrar denemek için OK)" };
        r.font.draw_wrapped(px + 60.0 * k, py + 420.0 * k, 36.0 * k, 26.0 * k, [0.85, 0.9, 1.0, 0.95], msg, pw - 120.0 * k, 3);
        return anim;
    }

    let list_top = py + 96.0 * k;
    let step = 158.0 * k;
    let target_y = (s.st_sel.saturating_sub(2) as f32) * step;
    anim |= ease(&mut s.st_y, target_y, dt);

    glEnable(GL_SCISSOR_TEST);
    let sc_y = (r.sh - (py + ph - 16.0 * k)).max(0.0) as i32;
    let sc_h = ((py + ph - 16.0 * k) - list_top).max(0.0) as i32;
    glScissor(px as i32, sc_y, pw as i32, sc_h);

    for (i, item) in st.streams.iter().enumerate() {
        let y = list_top + i as f32 * step - s.st_y;
        if y + 144.0 * k < list_top || y > py + ph { continue; }
        let foc = s.st_area == 1 && i == s.st_sel;
        let bg = if foc { [0.15, 0.21, 0.42, 0.96] } else { [0.085, 0.12, 0.25, 0.85] };
        r.rect(px + 26.0 * k, y, pw - 52.0 * k, 144.0 * k, bg, 18.0 * k);
        r.font.draw_ellipsis(px + 48.0 * k, y + 40.0 * k, 24.0 * k, [1.0, 1.0, 1.0, 1.0], &item.title, pw - 260.0 * k);
        if !item.desc.is_empty() {
            r.font.draw_wrapped(px + 48.0 * k, y + 72.0 * k, 26.0 * k, 19.0 * k, [0.76, 0.82, 0.94, 0.92], &item.desc, pw - 260.0 * k, 2);
        }
        if !item.badges.is_empty() {
            r.font.draw_ellipsis(px + 48.0 * k, y + 128.0 * k, 18.0 * k, [0.45, 0.82, 1.0, 0.98], &item.badges, pw - 260.0 * k);
        }
        let aw = r.font.measure(&item.addon, 19.0 * k);
        r.font.draw_text(px + pw - 52.0 * k - aw, y + 40.0 * k, 19.0 * k, [0.65, 0.78, 0.98, 0.95], &item.addon);
        if !item.size.is_empty() {
            let szw = r.font.measure(&item.size, 20.0 * k);
            r.font.draw_text(px + pw - 52.0 * k - szw, y + 124.0 * k, 20.0 * k, [0.4, 0.9, 0.6, 0.98], &item.size);
        }
        if foc { r.border(px + 26.0 * k, y, pw - 52.0 * k, 144.0 * k, [1.0, 1.0, 1.0, 1.0], 18.0 * k, true); }
    }
    r.flush_text();
    glDisable(GL_SCISSOR_TEST);
    anim
}

unsafe fn draw_player(r: &mut RenderCtx, s: &mut UiData, k: f32, ox: f32, oy: f32, dt: f32) -> bool {
    let mut anim = false;
    let p = &s.player;

    if p.loading {
        r.rect(0.0, 0.0, r.sw, r.sh, [0.02, 0.03, 0.07, 0.92], 0.0);
        r.font.draw_centered(ox + 960.0 * k, oy + 460.0 * k, 46.0 * k, [1.0, 1.0, 1.0, 1.0], &p.title, 1400.0 * k);
        let msg = if p.loading_msg.is_empty() { "Yayın başlatılıyor…" } else { &p.loading_msg };
        r.font.draw_centered(ox + 960.0 * k, oy + 530.0 * k, 26.0 * k, [0.76, 0.84, 0.98, 0.95], msg, 1200.0 * k);
        if p.loading_progress > 0.0 {
            r.rect(ox + 710.0 * k, oy + 576.0 * k, 500.0 * k, 10.0 * k, [1.0, 1.0, 1.0, 0.25], 5.0 * k);
            r.rect(ox + 710.0 * k, oy + 576.0 * k, 500.0 * k * p.loading_progress.clamp(0.0, 1.0), 10.0 * k, [0.35, 0.68, 1.0, 1.0], 5.0 * k);
        }
        r.flush_text();
        return anim;
    }

    if !p.error.is_empty() {
        r.rect(0.0, 0.0, r.sw, r.sh, [0.01, 0.015, 0.03, 0.92], 0.0);
        r.font.draw_centered(ox + 960.0 * k, oy + 380.0 * k, 44.0 * k, [1.0, 0.45, 0.45, 1.0], "Oynatma Hatası", 1000.0 * k);
        r.font.draw_wrapped(ox + 360.0 * k, oy + 450.0 * k, 36.0 * k, 26.0 * k, [0.92, 0.94, 0.98, 0.95], &p.error, 1200.0 * k, 4);
        if p.can_switch_mpv {
            let b0 = s.pl_err_btn == 0;
            let b1 = s.pl_err_btn == 1;
            r.rect(ox + 660.0 * k, oy + 620.0 * k, 280.0 * k, 62.0 * k, if b0 { [1.0; 4] } else { [0.16, 0.22, 0.38, 0.9] }, 31.0 * k);
            r.font.draw_centered(ox + 800.0 * k, oy + 659.0 * k, 24.0 * k, if b0 { [0.05, 0.07, 0.14, 1.0] } else { [1.0; 4] }, "MPV Motoruna Geç", 260.0 * k);
            r.rect(ox + 980.0 * k, oy + 620.0 * k, 260.0 * k, 62.0 * k, if b1 { [1.0; 4] } else { [0.16, 0.22, 0.38, 0.9] }, 31.0 * k);
            r.font.draw_centered(ox + 1110.0 * k, oy + 659.0 * k, 24.0 * k, if b1 { [0.05, 0.07, 0.14, 1.0] } else { [1.0; 4] }, "Geri Dön", 240.0 * k);
        } else {
            r.rect(ox + 830.0 * k, oy + 620.0 * k, 260.0 * k, 62.0 * k, [1.0; 4], 31.0 * k);
            r.font.draw_centered(ox + 960.0 * k, oy + 659.0 * k, 24.0 * k, [0.05, 0.07, 0.14, 1.0], "Geri Dön", 240.0 * k);
        }
        r.flush_text();
        return anim;
    }

    if p.buffering {
        r.rect(ox + 800.0 * k, oy + 490.0 * k, 320.0 * k, 64.0 * k, [0.04, 0.06, 0.12, 0.82], 32.0 * k);
        r.font.draw_centered(ox + 960.0 * k, oy + 530.0 * k, 24.0 * k, [1.0, 1.0, 1.0, 0.95], "Tamponlanıyor…", 280.0 * k);
    }

    if !p.skip_label.is_empty() && p.drawer.is_empty() {
        let sy = if p.show_controls { oy + 760.0 * k } else { oy + 936.0 * k };
        let foc = (!p.show_controls) || s.pl_area == 2;
        r.rect(ox + 72.0 * k, sy, 320.0 * k, 66.0 * k, if foc { [1.0; 4] } else { [0.08, 0.11, 0.22, 0.88] }, 18.0 * k);
        r.font.draw_centered(ox + 232.0 * k, sy + 42.0 * k, 24.0 * k, if foc { [0.05, 0.07, 0.14, 1.0] } else { [1.0; 4] }, &p.skip_label, 290.0 * k);
    }

    if p.show_controls || p.show_seek {
        quad(&r.gl, r.sw, r.sh, 0.0, oy + 620.0 * k, r.sw, r.sh - (oy + 620.0 * k), 0, 6.0, [0.02, 0.03, 0.08, 0.88], 0.0);
        if p.show_controls {
            r.font.draw_ellipsis(ox + 72.0 * k, oy + 756.0 * k, 40.0 * k, [1.0; 4], &p.title, 1300.0 * k);
            if !p.subtitle.is_empty() {
                r.font.draw_ellipsis(ox + 72.0 * k, oy + 798.0 * k, 24.0 * k, [0.80, 0.86, 0.96, 0.95], &p.subtitle, 1300.0 * k);
            }
            if !p.badges.is_empty() {
                let bstr = p.badges.join("  ·  ");
                r.font.draw_ellipsis(ox + 72.0 * k, oy + 834.0 * k, 20.0 * k, [0.45, 0.80, 1.0, 0.96], &bstr, 1300.0 * k);
            }
        }
        if !p.is_live {
            let dur = p.dur_ms.max(1) as f32;
            let frac = (p.pos_ms as f32 / dur).clamp(0.0, 1.0);
            let bfrac = (p.buf_ms as f32 / dur).clamp(0.0, 1.0);
            let bar_y = if p.show_controls { oy + 876.0 * k } else { oy + 964.0 * k };
            let bar_foc = p.show_controls && s.pl_area == 0;
            let bh = if bar_foc { 14.0 * k } else { 8.0 * k };
            r.rect(ox + 72.0 * k, bar_y, 1776.0 * k, bh, [1.0, 1.0, 1.0, if bar_foc { 0.42 } else { 0.25 }], bh * 0.5);
            if bfrac > frac {
                r.rect(ox + 72.0 * k, bar_y, 1776.0 * k * bfrac, bh, [0.4, 0.7, 1.0, 0.4], bh * 0.5);
            }
            r.rect(ox + 72.0 * k, bar_y, 1776.0 * k * frac, bh, if bar_foc { [1.0; 4] } else { [0.35, 0.68, 1.0, 1.0] }, bh * 0.5);
        }
        if p.show_controls {
            let btns = [
                if p.playing { "Duraklat" } else { "Oynat" },
                "Sonraki",
                "Altyazı",
                "Ses",
                "Kaynaklar",
                "Hız",
                "Oran",
                &p.engine,
                "Bilgi",
            ];
            let mut bx = ox + 72.0 * k;
            for (i, &lbl) in btns.iter().enumerate() {
                let foc = s.pl_area == 1 && i == s.pl_btn;
                let bw = r.font.measure(lbl, 21.0 * k) + 34.0 * k;
                r.rect(bx, oy + 932.0 * k, bw, 50.0 * k, if foc { [1.0; 4] } else { [0.12, 0.16, 0.30, 0.85] }, 25.0 * k);
                r.font.draw_centered(bx + bw * 0.5, oy + 964.0 * k, 21.0 * k, if foc { [0.05, 0.07, 0.14, 1.0] } else { [1.0; 4] }, lbl, bw - 14.0 * k);
                bx += bw + 10.0 * k;
            }
        }
        let tstr = if p.is_live { "CANLI".to_string() } else { format!("{} / {}", fmt_time(p.pos_ms), fmt_time(p.dur_ms)) };
        let tw = r.font.measure(&tstr, 24.0 * k);
        r.font.draw_text(ox + 1848.0 * k - tw, oy + 966.0 * k, 24.0 * k, [1.0, 1.0, 1.0, 0.95], &tstr);
    }

    // Right Drawer
    if !p.drawer.is_empty() {
        let (dx, dy, dw, dh) = (ox + 1140.0 * k, oy + 36.0 * k, 720.0 * k, 1008.0 * k);
        r.rect(dx, dy, dw, dh, [0.045, 0.068, 0.155, 0.95], 24.0 * k);
        r.border(dx, dy, dw, dh, [1.0, 1.0, 1.0, 0.16], 24.0 * k, false);
        let dtitle = match p.drawer.as_str() {
            "audio" => "Ses Ayarları & Trackler",
            "subtitle" => "Altyazı Seçimi & Stil",
            "sources" => "Kaynak Değiştir",
            _ => "Akış & Dolby Vision Bilgisi",
        };
        r.font.draw_text(dx + 32.0 * k, dy + 56.0 * k, 32.0 * k, [1.0; 4], dtitle);
        r.flush_text();

        let mut rows: Vec<(String, String, bool)> = Vec::new();
        match p.drawer.as_str() {
            "audio" => {
                for t in &p.audio_tracks {
                    rows.push((t.name.clone(), if t.selected { format!("✓ {}", t.detail) } else { t.detail.clone() }, t.selected));
                }
                rows.push(("Ses Gecikmesi (Sol/Sağ ±50ms)".into(), format!("{:+} ms", p.audio_delay_ms), false));
                rows.push(("Gece Modu".into(), p.night_mode.clone(), false));
            }
            "subtitle" => {
                rows.push(("Altyazıyı Kapat".into(), String::new(), false));
                rows.push(("Boyut (Sol/Sağ ±10%)".into(), format!("%{}", p.sub_size), false));
                rows.push(("Gecikme (Sol/Sağ ±0.25s)".into(), format!("{:+.2}s", p.sub_delay_ms as f32 / 1000.0), false));
                for t in &p.sub_tracks {
                    rows.push((t.name.clone(), if t.selected { format!("✓ {}", t.detail) } else { t.detail.clone() }, t.selected));
                }
                for t in &p.addon_subs {
                    rows.push((format!("[Addon] {}", t.name), if t.selected { format!("✓ {}", t.detail) } else { t.detail.clone() }, t.selected));
                }
            }
            "sources" => {
                for st in &p.sources {
                    rows.push((st.title.clone(), format!("{} · {}", st.addon, st.size), false));
                }
                if rows.is_empty() { rows.push(("Kaynaklar yükleniyor…".into(), String::new(), false)); }
            }
            _ => {
                for inf in &p.info {
                    rows.push((inf.key.clone(), inf.value.clone(), false));
                }
            }
        }

        let list_top = dy + 88.0 * k;
        let step = 88.0 * k;
        let target_y = (s.pl_dsel.saturating_sub(4) as f32) * step;
        anim |= ease(&mut s.pl_dy, target_y, dt);

        glEnable(GL_SCISSOR_TEST);
        glScissor(dx as i32, (r.sh - (dy + dh - 20.0 * k)).max(0.0) as i32, dw as i32, ((dy + dh - 20.0 * k) - list_top).max(0.0) as i32);
        for (i, (t, sub, sel)) in rows.iter().enumerate() {
            let y = list_top + i as f32 * step - s.pl_dy;
            if y + 78.0 * k < list_top || y > dy + dh { continue; }
            let foc = i == s.pl_dsel;
            let bg = if foc { [0.16, 0.22, 0.44, 0.96] } else { [0.08, 0.11, 0.23, 0.82] };
            r.rect(dx + 24.0 * k, y, dw - 48.0 * k, 78.0 * k, bg, 16.0 * k);
            let tcol = if *sel { [0.40, 0.88, 0.62, 1.0] } else { [1.0; 4] };
            r.font.draw_ellipsis(dx + 44.0 * k, y + 34.0 * k, 22.0 * k, tcol, t, dw - 100.0 * k);
            if !sub.is_empty() {
                r.font.draw_ellipsis(dx + 44.0 * k, y + 62.0 * k, 18.0 * k, [0.74, 0.80, 0.94, 0.9], sub, dw - 100.0 * k);
            }
            if foc { r.border(dx + 24.0 * k, y, dw - 48.0 * k, 78.0 * k, [1.0; 4], 16.0 * k, true); }
        }
        r.flush_text();
        glDisable(GL_SCISSOR_TEST);
    }

    r.flush_text();
    anim
}

unsafe fn draw_settings(r: &mut RenderCtx, s: &mut UiData, k: f32, ox: f32, oy: f32, dt: f32) -> bool {
    let mut anim = false;
    r.font.draw_text(ox + 90.0 * k, oy + 120.0 * k, 48.0 * k, [1.0; 4], "Ayarlar & Motor");
    r.font.draw_text(ox + 90.0 * k, oy + 166.0 * k, 23.0 * k, [0.7, 0.78, 0.94, 0.9], "Debrid, Dolby Vision, Ses ve Eklentiler");
    if !s.settings.status_msg.is_empty() {
        r.font.draw_ellipsis(ox + 90.0 * k, oy + 218.0 * k, 22.0 * k, [0.4, 0.9, 0.6, 1.0], &s.settings.status_msg, 520.0 * k);
    }
    r.flush_text();

    let rows = settings_rows(&s.settings);
    let step = 88.0 * k;
    let target_y = (s.set_sel.saturating_sub(4) as f32) * step;
    anim |= ease(&mut s.set_y, target_y, dt);

    let (lx, top) = (ox + 640.0 * k, oy + 76.0 * k);
    glEnable(GL_SCISSOR_TEST);
    glScissor(lx as i32, (40.0 * k) as i32, (1220.0 * k) as i32, (r.sh - top - 40.0 * k).max(0.0) as i32);

    for (i, (sec, title, val, _)) in rows.iter().enumerate() {
        let y = top + i as f32 * step - s.set_y;
        if y + 76.0 * k < top || y > r.sh { continue; }
        let foc = i == s.set_sel;
        let bg = if foc { [0.95, 0.95, 0.99, 1.0] } else { [0.08, 0.115, 0.24, 0.84] };
        r.rect(lx, y, 1180.0 * k, 76.0 * k, bg, 18.0 * k);
        let fg = if foc { [0.06, 0.08, 0.16, 1.0] } else { [1.0; 4] };
        let subc = if foc { [0.28, 0.34, 0.50, 1.0] } else { [0.64, 0.72, 0.88, 0.9] };
        r.font.draw_text(lx + 28.0 * k, y + 26.0 * k, 15.0 * k, subc, sec);
        r.font.draw_ellipsis(lx + 28.0 * k, y + 56.0 * k, 24.0 * k, fg, title, 780.0 * k);
        let vw = r.font.measure(val, 22.0 * k);
        r.font.draw_text(lx + 1148.0 * k - vw, y + 48.0 * k, 22.0 * k, if foc { [0.12, 0.32, 0.78, 1.0] } else { [0.55, 0.82, 1.0, 1.0] }, val);
    }
    r.flush_text();
    glDisable(GL_SCISSOR_TEST);
    anim
}

unsafe fn draw_keyboard(r: &mut RenderCtx, s: &UiData, k: f32, ox: f32, oy: f32) {
    r.rect(0.0, 0.0, r.sw, r.sh, [0.01, 0.015, 0.04, 0.78], 0.0);
    let (kx, ky, kw, kh) = (ox + 210.0 * k, oy + 120.0 * k, 1500.0 * k, 820.0 * k);
    r.rect(kx, ky, kw, kh, [0.05, 0.075, 0.16, 0.96], 28.0 * k);
    r.border(kx, ky, kw, kh, [1.0, 1.0, 1.0, 0.22], 28.0 * k, false);

    r.font.draw_ellipsis(kx + 46.0 * k, ky + 58.0 * k, 30.0 * k, [1.0; 4], &s.kb_title, kw - 92.0 * k);
    r.rect(kx + 46.0 * k, ky + 88.0 * k, kw - 92.0 * k, 82.0 * k, [0.09, 0.13, 0.26, 1.0], 18.0 * k);
    r.border(kx + 46.0 * k, ky + 88.0 * k, kw - 92.0 * k, 82.0 * k, [0.38, 0.68, 1.0, 0.9], 18.0 * k, false);
    let disp = if s.kb_val.is_empty() { "Yazmaya başlayın…".to_string() } else { format!("{}|", s.kb_val) };
    let dcol = if s.kb_val.is_empty() { [0.55, 0.62, 0.78, 0.9] } else { [1.0; 4] };
    r.font.draw_ellipsis(kx + 72.0 * k, ky + 139.0 * k, 28.0 * k, dcol, &disp, kw - 144.0 * k);

    let grid = kb_grid(s.kb_caps, s.kb_sym);
    let mut y = ky + 204.0 * k;
    for (ri, row) in grid.iter().enumerate() {
        let key_h = if ri == 0 { 70.0 * k } else { 96.0 * k };
        let gap = 12.0 * k;
        let avail = (kw - 92.0 * k) - gap * (row.len().saturating_sub(1) as f32);
        let key_w = avail / row.len() as f32;
        let mut x = kx + 46.0 * k;
        for (ci, &label) in row.iter().enumerate() {
            let foc = ri == s.kb_row && ci == s.kb_col;
            let bg = if foc { [0.96, 0.96, 1.0, 1.0] }
                     else if ri == 0 && ci == 0 { [0.16, 0.42, 0.90, 0.95] }
                     else if ri == 0 && ci + 1 == row.len() { [0.55, 0.16, 0.20, 0.85] }
                     else { [0.10, 0.14, 0.28, 0.92] };
            let fg = if foc { [0.05, 0.07, 0.14, 1.0] } else { [1.0; 4] };
            r.rect(x, y, key_w, key_h, bg, 14.0 * k);
            let fpx = if ri == 0 || label.chars().count() > 2 { 20.0 * k } else { 28.0 * k };
            r.font.draw_centered(x + key_w * 0.5, y + key_h * 0.5 + fpx * 0.35, fpx, fg, label, key_w - 8.0 * k);
            x += key_w + gap;
        }
        y += key_h + 16.0 * k;
    }
}
