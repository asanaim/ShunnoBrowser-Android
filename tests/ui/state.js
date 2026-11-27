// A ChromeSnapshot with every field the Android host sends (MainActivity.snapshot).
window.makeState = function (over) {
  const tab = (id, title, url, extra) => Object.assign({ id, title, url, incognito: false, pinned: false, playing_audio: false, muted: false, sleeping: false, group: null, favicon: '' }, extra || {});
  const s = {
    version: '1.0.0', ffmpeg_available: true, ffmpeg_status: 'Built in (Android MediaMuxer)', ytdlp_status: 'Not available on Android',
    adblock_status: 'EasyList + EasyPrivacy (139,479 rules)',
    filters: { lists: [{ id: 'easylist', name: 'EasyList', group: 'Ads', on: true, have: true }, { id: 'easyprivacy', name: 'EasyPrivacy', group: 'Privacy', on: true, have: true }], auto_update: true, interval_days: 7, user_rules: 0, status: 'EasyList + EasyPrivacy (139,479 rules)', notice: '', busy: false },
    update_kind: '', update_label: '', is_fullscreen: false, is_maximized: true, import_sources: [], menu_note: '', peek: null,
    pw_offer: null, passwords: [], pw_status: '', pw_csv_pending: false, force_dark_active: false, snap_native: false, perm_prompt: null,
    permissions: [], tab_groups: [], window_key: 1, extensions: [], ext_notice: null, other_windows: [], name_group: null,
    active_reader_available: false, import_status: '', has_closed_tabs: false, find_current: 0, find_total: 0,
    tabs: [tab(1, 'Prothom Alo', 'https://www.prothomalo.com/'), tab(2, 'New Tab', 'shunno://newtab')],
    active_tab: 0, split_tab: null, active_url: 'https://www.prothomalo.com/', active_host: 'www.prothomalo.com', active_zoom: 1, active_reader: false,
    site_data_cleared: false,
    site: { adblock: true, js_enabled: true, images_enabled: true, mobile_ua: true, sponsorblock: true, auto_reject_cookies: true, fp_protect: true, zoom: 1 },
    global: { full_dark_mode: false, background_media_play: true, strip_tracking_params: true, block_popups: true, auto_pip_on_blur: false, auto_clean_completed: false, max_concurrent_downloads: 3, on_queue_complete: 'NONE', custom_downloads_dir: null, save_passwords: true, auto_update: true, https_only: true, strict_tracking: true, auto_archive_hours: 0, peek_links: true, show_favorites_bar: false, favorites_migrated: true, theme_mode: 'system', force_dark_pages: false, download_takeover: true, reader_prefs: '{"size":19,"font":"serif","theme":"auto","width":"normal"}', little_for_links: true, approved_script_hashes: [], quick_shortcuts: [{ title: 'YouTube', url: 'https://www.youtube.com' }], default_threads: 16, speed_limit_bps: 0, active_search_engine: 0, search_engines: [{ name: 'DuckDuckGo', query_url: 'https://duckduckgo.com/?q=%s' }, { name: 'Google', query_url: 'https://www.google.com/search?q=%s' }] },
    blocked_count: 14, streams: [], bookmarks: [], history: [], userscripts: [], duplicate_alert: null,
    downloads: [{ id: 1, url: 'https://releases.ubuntu.com/x.iso', file_name: 'ubuntu.iso', total_bytes: 4000000000, downloaded_bytes: 1200000000, status: 'DOWNLOADING', speed_bps: 5200000, threads: 16, category: 'Archives', supports_ranges: true, referer: null, cookie: null, saved_path: null, error_message: null, segment_map: '[████▓▓▒▒░░░░░░░░]', scheduled_start_epoch: null, kind: '', audio_url: null, sha256: null }],
  };
  return Object.assign(s, over || {});
};
