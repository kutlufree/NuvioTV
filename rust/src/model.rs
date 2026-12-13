use serde::Deserialize;

#[derive(Deserialize, Default, Clone)]
#[serde(default)]
pub struct CardItem {
    pub id: String,
    pub item_type: String,
    pub video_id: String,
    pub addon_url: String,
    pub title: String,
    pub poster: String,
    pub backdrop: String,
    pub desc: String,
    pub info: String,
    pub badge: String,
    pub prog: f32,
    pub season: i32,
    pub episode: i32,
    pub is_cw: bool,
}

#[derive(Deserialize, Default, Clone)]
#[serde(default)]
pub struct CatalogLine {
    pub title: String,
    pub items: Vec<CardItem>,
}

#[derive(Deserialize, Default, Clone)]
#[serde(default)]
pub struct HomeState {
    pub profile_name: String,
    pub loading: bool,
    pub cw: Vec<CardItem>,
    pub rows: Vec<CatalogLine>,
}

#[derive(Deserialize, Default, Clone)]
#[serde(default)]
pub struct EpisodeItem {
    pub id: String,
    pub season: i32,
    pub episode: i32,
    pub title: String,
    pub desc: String,
    pub thumb: String,
    pub released: String,
    pub prog: f32,
    pub watched: bool,
}

#[derive(Deserialize, Default, Clone)]
#[serde(default)]
pub struct DetailState {
    pub loading: bool,
    pub error: String,
    pub id: String,
    pub item_type: String,
    pub title: String,
    pub poster: String,
    pub backdrop: String,
    pub year: String,
    pub rating: String,
    pub runtime: String,
    pub genres: String,
    pub desc: String,
    pub play_label: String,
    pub seasons: Vec<i32>,
    pub selected_season: i32,
    pub episodes: Vec<EpisodeItem>,
}

#[derive(Deserialize, Default, Clone)]
#[serde(default)]
pub struct ChipItem {
    pub key: String,
    pub label: String,
    pub status: i32,
}

#[derive(Deserialize, Default, Clone)]
#[serde(default)]
pub struct StreamItem {
    pub idx: usize,
    pub title: String,
    pub desc: String,
    pub addon: String,
    pub size: String,
    pub badges: String,
}

#[derive(Deserialize, Default, Clone)]
#[serde(default)]
pub struct StreamsState {
    pub title: String,
    pub subtitle: String,
    pub backdrop: String,
    pub loading: bool,
    pub resolving: bool,
    pub resolving_msg: String,
    pub error: String,
    pub selected_filter: String,
    pub chips: Vec<ChipItem>,
    pub streams: Vec<StreamItem>,
}

#[derive(Deserialize, Default, Clone)]
#[serde(default)]
pub struct SearchState {
    pub query: String,
    pub loading: bool,
    pub items: Vec<CardItem>,
}

#[derive(Deserialize, Default, Clone)]
#[serde(default)]
pub struct TrackItem {
    pub idx: i32,
    pub name: String,
    pub detail: String,
    pub selected: bool,
    pub addon_id: String,
}

#[derive(Deserialize, Default, Clone)]
#[serde(default)]
pub struct InfoItem {
    pub key: String,
    pub value: String,
}

#[derive(Deserialize, Default, Clone)]
#[serde(default)]
pub struct PlayerState {
    pub active: bool,
    pub loading: bool,
    pub loading_msg: String,
    pub loading_progress: f32,
    pub playing: bool,
    pub buffering: bool,
    pub title: String,
    pub subtitle: String,
    pub badges: Vec<String>,
    pub pos_ms: i64,
    pub dur_ms: i64,
    pub buf_ms: i64,
    pub is_live: bool,
    pub speed: f32,
    pub aspect: String,
    pub engine: String,
    pub show_controls: bool,
    pub show_seek: bool,
    pub error: String,
    pub can_switch_mpv: bool,
    pub skip_label: String,
    pub drawer: String,
    pub audio_tracks: Vec<TrackItem>,
    pub sub_tracks: Vec<TrackItem>,
    pub addon_subs: Vec<TrackItem>,
    pub sources: Vec<StreamItem>,
    pub info: Vec<InfoItem>,
    pub audio_delay_ms: i32,
    pub sub_delay_ms: i32,
    pub sub_size: i32,
    pub night_mode: String,
}

#[derive(Deserialize, Default, Clone)]
#[serde(default)]
pub struct AddonItem {
    pub url: String,
    pub name: String,
    pub version: String,
    pub enabled: bool,
}

#[derive(Deserialize, Default, Clone)]
#[serde(default)]
pub struct SettingsState {
    pub debrid_enabled: bool,
    pub debrid_provider: String,
    pub rd_key_set: bool,
    pub tb_key_set: bool,
    pub pm_key_set: bool,
    pub engine: String,
    pub afr_mode: String,
    pub dv5_to_81: bool,
    pub dv7_mode: String,
    pub strip_hdr10_plus: bool,
    pub decoder_priority: i32,
    pub downmix: bool,
    pub audio_lang: String,
    pub sub_lang: String,
    pub sub_size: i32,
    pub use_libass: bool,
    pub addons: Vec<AddonItem>,
    pub status_msg: String,
}

#[derive(Deserialize, Default, Clone)]
#[serde(default)]
pub struct RootPayload {
    pub screen: Option<String>,
    pub home: Option<HomeState>,
    pub detail: Option<DetailState>,
    pub streams: Option<StreamsState>,
    pub search: Option<SearchState>,
    pub player: Option<PlayerState>,
    pub settings: Option<SettingsState>,
}
