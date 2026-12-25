use jni::objects::{JByteArray, JClass, JFloatArray, JString};
use jni::sys::{jfloat, jfloatArray, jint, jsize, jstring};
use jni::JNIEnv;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};

#[derive(Debug, Deserialize)]
struct InstalledApp {
    label: String,
    package_name: String,
}

#[derive(Debug, Serialize)]
struct MatchResult {
    matched: bool,
    label: String,
    package_name: String,
    score: f64,
}

fn normalize_text(raw: &str) -> String {
    let mut out = String::with_capacity(raw.len());
    let mut last_space = true;
    for ch in raw.chars() {
        if ch.is_ascii_alphanumeric() {
            out.push(ch.to_ascii_lowercase());
            last_space = false;
        } else if !last_space {
            out.push(' ');
            last_space = true;
        }
    }
    out.trim().to_string()
}

fn levenshtein(a: &str, b: &str) -> usize {
    let b_chars: Vec<char> = b.chars().collect();
    let mut dp: Vec<usize> = (0..=b_chars.len()).collect();
    for (i, ca) in a.chars().enumerate() {
        let mut prev = dp[0];
        dp[0] = i + 1;
        for (j, cb) in b_chars.iter().enumerate() {
            let temp = dp[j + 1];
            let cost = if ca == *cb { 0 } else { 1 };
            dp[j + 1] = (dp[j + 1] + 1).min(dp[j] + 1).min(prev + cost);
            prev = temp;
        }
    }
    dp[b_chars.len()]
}

fn similarity(a: &str, b: &str) -> f64 {
    let max_len = a.len().max(b.len());
    if max_len == 0 {
        return 1.0;
    }
    1.0 - (levenshtein(a, b) as f64 / max_len as f64)
}

fn matches_wake_word(token: &str, wake_word: &str) -> bool {
    if token == wake_word {
        return true;
    }
    if wake_word == "jarvis" {
        if matches!(
            token,
            "jarves"
                | "jarvus"
                | "jervis"
                | "jarviz"
                | "jarviss"
                | "jarvas"
                | "jervus"
                | "garvis"
                | "javis"
                | "charvis"
                | "harvis"
        ) {
            return true;
        }
    }
    let max_dist = if wake_word.len() >= 6 { 2 } else { 1 };
    let min_len = 3usize.max(wake_word.len().saturating_sub(2));
    token.len() >= min_len && levenshtein(token, wake_word) <= max_dist
}

fn confirm_and_strip_wake_word(text: &str, wake_word: &str) -> Option<String> {
    let norm = normalize_text(text);
    if norm.is_empty() {
        return None;
    }
    let wake = normalize_text(wake_word);
    if wake.is_empty() {
        return None;
    }
    let words: Vec<&str> = norm.split(' ').collect();
    let idx = words.iter().position(|w| matches_wake_word(w, &wake))?;

    let after = words[idx + 1..].join(" ").trim().to_string();
    let before_end = if idx > 0 && matches!(words[idx - 1], "hey" | "hi" | "ok" | "okay") {
        idx - 1
    } else {
        idx
    };
    let before = words[..before_end].join(" ").trim().to_string();
    let cmd = if !after.is_empty() { after } else { before };
    if matches!(cmd.as_str(), "hey" | "hi" | "ok" | "okay") {
        Some(String::new())
    } else {
        Some(cmd)
    }
}

/// Extracts a safe, reversible app name for speculative early launch while the user is still speaking.
/// Returns "" if the utterance has negations/corrections or doesn't clearly contain `open|launch|start <app>`.
fn extract_early_open_app(raw: &str) -> String {
    let norm = normalize_text(raw);
    if norm.is_empty() {
        return String::new();
    }
    let words: Vec<&str> = norm.split(' ').collect();
    // Bail out if the user is negating or correcting themselves mid-sentence
    if words
        .iter()
        .any(|w| matches!(*w, "not" | "dont" | "no" | "wait" | "cancel" | "never" | "instead"))
    {
        return String::new();
    }
    let verb_idx = match words
        .iter()
        .position(|w| matches!(*w, "open" | "launch" | "start"))
    {
        Some(i) => i,
        None => return String::new(),
    };
    let rest = &words[verb_idx + 1..];
    if rest.is_empty() {
        return String::new();
    }
    // Skip filler article like "the"
    let start_idx = if rest[0] == "the" { 1 } else { 0 };
    if start_idx >= rest.len() {
        return String::new();
    }
    let mut app_words = Vec::new();
    let mut saw_boundary = false;
    for w in &rest[start_idx..] {
        if matches!(
            *w,
            "and" | "then" | "to" | "for" | "so" | "please" | "search" | "play" | "message" | "send"
        ) {
            saw_boundary = true;
            break;
        }
        if app_words.len() >= 3 {
            break;
        }
        app_words.push(*w);
    }
    if app_words.is_empty() {
        return String::new();
    }
    // Require either a clear connector boundary after the app name, or a single/short complete name
    // with >= 3 chars so we don't fire on "open s..." mid-word.
    let joined = app_words.join(" ");
    if !saw_boundary && joined.len() < 4 {
        return String::new();
    }
    joined
}

fn find_best_app(query: &str, apps: &[InstalledApp]) -> MatchResult {
    let target = normalize_text(query);
    if target.is_empty() || apps.is_empty() {
        return MatchResult {
            matched: false,
            label: String::new(),
            package_name: String::new(),
            score: 0.0,
        };
    }

    for app in apps {
        if normalize_text(&app.label) == target {
            return MatchResult {
                matched: true,
                label: app.label.clone(),
                package_name: app.package_name.clone(),
                score: 1.0,
            };
        }
    }

    let mut best_sub: Option<(&InstalledApp, usize)> = None;
    for app in apps {
        let norm = normalize_text(&app.label);
        if norm.contains(&target) || target.contains(&norm) {
            let diff = norm.len().abs_diff(target.len());
            if best_sub.map(|(_, d)| diff < d).unwrap_or(true) {
                best_sub = Some((app, diff));
            }
        }
    }
    if let Some((app, _)) = best_sub {
        return MatchResult {
            matched: true,
            label: app.label.clone(),
            package_name: app.package_name.clone(),
            score: 0.92,
        };
    }

    let mut best_app: Option<&InstalledApp> = None;
    let mut best_score = 0.0f64;
    for app in apps {
        let norm = normalize_text(&app.label);
        let sim = similarity(&target, &norm);
        if sim > best_score {
            best_score = sim;
            best_app = Some(app);
        }
    }

    if let Some(app) = best_app {
        if best_score >= 0.55 {
            return MatchResult {
                matched: true,
                label: app.label.clone(),
                package_name: app.package_name.clone(),
                score: best_score,
            };
        }
    }

    MatchResult {
        matched: false,
        label: String::new(),
        package_name: String::new(),
        score: best_score,
    }
}

fn build_tools_schema() -> Value {
    json!([
        {
            "type": "function",
            "function": {
                "name": "open_intent",
                "description": "One-jump Android Intent shortcut to skip UI clicking. Automatically returns the refreshed `screen` tree so you can read results right away.",
                "parameters": {
                    "type": "object",
                    "properties": {
                        "kind": {
                            "type": "string",
                            "enum": [
                                "google_search",
                                "youtube_search",
                                "maps_search",
                                "maps_navigate",
                                "open_url",
                                "settings",
                                "set_timer",
                                "set_alarm"
                            ],
                            "description": "Intent type to launch"
                        },
                        "query": {
                            "type": "string",
                            "description": "Search text, https:// URL, settings key (wifi, bluetooth, display, sound, battery, apps, accessibility), or optional label for timer/alarm"
                        },
                        "duration_seconds": {
                            "type": "integer",
                            "description": "Timer duration in seconds (used when kind=set_timer)"
                        },
                        "hour": {
                            "type": "integer",
                            "description": "Alarm hour 0-23 (used when kind=set_alarm)"
                        },
                        "minutes": {
                            "type": "integer",
                            "description": "Alarm minutes 0-59 (used when kind=set_alarm)"
                        }
                    },
                    "required": ["kind"]
                }
            }
        },
        {
            "type": "function",
            "function": {
                "name": "open_app",
                "description": "Open an installed Android app by name (e.g. YouTube, Spotify, Settings). Automatically returns the refreshed `screen` tree.",
                "parameters": {
                    "type": "object",
                    "properties": {
                        "app_name": { "type": "string", "description": "App display name to open" }
                    },
                    "required": ["app_name"]
                }
            }
        },
        {
            "type": "function",
            "function": {
                "name": "play_music",
                "description": "Start playing music by song, artist, playlist, or genre using Android's media search intent.",
                "parameters": {
                    "type": "object",
                    "properties": {
                        "query": { "type": "string", "description": "Song, artist, or genre to play" }
                    },
                    "required": ["query"]
                }
            }
        },
        {
            "type": "function",
            "function": {
                "name": "close_app",
                "description": "Force-stop an app by name (requires optional Shizuku elevated permission).",
                "parameters": {
                    "type": "object",
                    "properties": {
                        "app_name": { "type": "string", "description": "App display name to close" }
                    },
                    "required": ["app_name"]
                }
            }
        },
        {
            "type": "function",
            "function": {
                "name": "tap_xy",
                "description": "Tap raw screen coordinates (x, y) via optional Shizuku elevated permission. Use only when click_element fails or UI isn't accessible. Automatically returns the refreshed `screen` tree.",
                "parameters": {
                    "type": "object",
                    "properties": {
                        "x": { "type": "integer", "description": "Horizontal pixel coordinate" },
                        "y": { "type": "integer", "description": "Vertical pixel coordinate" }
                    },
                    "required": ["x", "y"]
                }
            }
        },
        {
            "type": "function",
            "function": {
                "name": "read_screen",
                "description": "Read the current Android screen via Accessibility Service. Action tools already attach `screen`, so call this only when no action ran yet.",
                "parameters": { "type": "object", "properties": {} }
            }
        },
        {
            "type": "function",
            "function": {
                "name": "click_element",
                "description": "Click a UI element by its integer id from `screen`. Automatically returns the refreshed `screen` tree.",
                "parameters": {
                    "type": "object",
                    "properties": {
                        "id": { "type": "integer", "description": "Node id from read_screen" }
                    },
                    "required": ["id"]
                }
            }
        },
        {
            "type": "function",
            "function": {
                "name": "type_text",
                "description": "Type text into an editable field by its integer id from `screen`. Automatically returns the refreshed `screen` tree.",
                "parameters": {
                    "type": "object",
                    "properties": {
                        "id": { "type": "integer", "description": "Editable node id from read_screen" },
                        "text": { "type": "string", "description": "Text to enter" }
                    },
                    "required": ["id", "text"]
                }
            }
        },
        {
            "type": "function",
            "function": {
                "name": "submit",
                "description": "Press Enter/Search in the currently focused text field (Android 11+). Automatically returns the refreshed `screen` tree.",
                "parameters": { "type": "object", "properties": {} }
            }
        },
        {
            "type": "function",
            "function": {
                "name": "see_screen",
                "description": "Take a screenshot of the current screen and return it as an image. Use only when read_screen isn't enough (such as for thumbnails or visual content).",
                "parameters": { "type": "object", "properties": {} }
            }
        },
        {
            "type": "function",
            "function": {
                "name": "scroll_screen",
                "description": "Scroll the current screen up or down. Automatically returns the refreshed `screen` tree.",
                "parameters": {
                    "type": "object",
                    "properties": {
                        "direction": { "type": "string", "enum": ["down", "up"] }
                    },
                    "required": ["direction"]
                }
            }
        },
        {
            "type": "function",
            "function": {
                "name": "press_back",
                "description": "Press the Android system Back button. Automatically returns the refreshed `screen` tree.",
                "parameters": { "type": "object", "properties": {} }
            }
        },
        {
            "type": "function",
            "function": {
                "name": "go_home",
                "description": "Go to the Android home screen. Automatically returns the refreshed `screen` tree.",
                "parameters": { "type": "object", "properties": {} }
            }
        }
    ])
}

fn jstring_to_string(env: &mut JNIEnv, input: JString) -> String {
    env.get_string(&input)
        .map(|s| s.into())
        .unwrap_or_default()
}

fn string_to_jstring(env: &JNIEnv, value: String) -> jstring {
    env.new_string(value)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_voicelauncher_RustBridge_nativeNormalize(
    mut env: JNIEnv,
    _class: JClass,
    input: JString,
) -> jstring {
    let raw = jstring_to_string(&mut env, input);
    string_to_jstring(&env, normalize_text(&raw))
}

#[no_mangle]
pub extern "system" fn Java_com_voicelauncher_RustBridge_nativeMatchApp(
    mut env: JNIEnv,
    _class: JClass,
    query: JString,
    apps_json: JString,
) -> jstring {
    let q = jstring_to_string(&mut env, query);
    let json_str = jstring_to_string(&mut env, apps_json);
    let apps: Vec<InstalledApp> = serde_json::from_str(&json_str).unwrap_or_default();
    let result = find_best_app(&q, &apps);
    let out = serde_json::to_string(&result).unwrap_or_else(|_| "{}".to_string());
    string_to_jstring(&env, out)
}

#[no_mangle]
pub extern "system" fn Java_com_voicelauncher_RustBridge_nativeGetToolsJson(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    let out = serde_json::to_string(&build_tools_schema()).unwrap_or_else(|_| "[]".to_string());
    string_to_jstring(&env, out)
}

#[no_mangle]
pub extern "system" fn Java_com_voicelauncher_RustBridge_nativeExtractCommand(
    mut env: JNIEnv,
    _class: JClass,
    transcript: JString,
    wake_word: JString,
    is_armed: bool,
) -> jstring {
    let text = normalize_text(&jstring_to_string(&mut env, transcript));
    let wake = normalize_text(&jstring_to_string(&mut env, wake_word));

    let res = if !wake.is_empty() && text.contains(&wake) {
        let idx = text.find(&wake).unwrap() + wake.len();
        let after = text[idx..].trim().to_string();
        if after.is_empty() {
            json!({ "action": "arm", "command": "" })
        } else {
            json!({ "action": "command", "command": after })
        }
    } else if is_armed && !text.is_empty() {
        json!({ "action": "command", "command": text })
    } else {
        json!({ "action": "ignore", "command": "" })
    };

    string_to_jstring(&env, res.to_string())
}

#[no_mangle]
pub extern "system" fn Java_com_voicelauncher_RustBridge_nativeConfirmWakeWord(
    mut env: JNIEnv,
    _class: JClass,
    transcript: JString,
    wake_word: JString,
) -> jstring {
    let text = jstring_to_string(&mut env, transcript);
    let wake = jstring_to_string(&mut env, wake_word);
    let res = match confirm_and_strip_wake_word(&text, &wake) {
        Some(cmd) => json!({ "matched": true, "command": cmd }),
        None => json!({ "matched": false, "command": "" }),
    };
    string_to_jstring(&env, res.to_string())
}

#[no_mangle]
pub extern "system" fn Java_com_voicelauncher_RustBridge_nativeExtractEarlyOpenApp(
    mut env: JNIEnv,
    _class: JClass,
    transcript: JString,
) -> jstring {
    let text = jstring_to_string(&mut env, transcript);
    string_to_jstring(&env, extract_early_open_app(&text))
}

/// Single-pass, zero-allocation audio DSP for a PCM-16 mono chunk.
/// Writes [boostedLevel, band0..band7] into `out_metrics` and returns raw RMS (0..1).
#[no_mangle]
pub extern "system" fn Java_com_voicelauncher_RustBridge_nativeAnalyzePcmChunk(
    env: JNIEnv,
    _class: JClass,
    pcm: JByteArray,
    length: jint,
    out_metrics: JFloatArray,
) -> jfloat {
    let len = length.max(0) as usize;
    let mut stack_buf = [0i8; 8192];
    let mut heap_buf: Vec<i8>;
    let raw: &mut [i8] = if len <= stack_buf.len() {
        &mut stack_buf[..len]
    } else {
        heap_buf = vec![0i8; len];
        &mut heap_buf[..]
    };
    if env.get_byte_array_region(&pcm, 0, raw).is_err() {
        return 0.0;
    }

    let sample_count = len / 2;
    if sample_count == 0 {
        return 0.0;
    }

    let mut sum_sq = 0.0f64;
    let mut bands = [0.0f32; 8];
    let band_size = (sample_count / 8).max(1);
    let mut prev_sample = 0i16;

    for i in 0..sample_count {
        let lo = raw[i * 2] as u8 as i16;
        let hi = raw[i * 2 + 1] as i16;
        let sample = (hi << 8) | lo;
        let norm = sample as f64 / 32768.0;
        sum_sq += norm * norm;

        let delta = (sample as i32 - prev_sample as i32).abs() as f64 / 32768.0;
        prev_sample = sample;
        let band_idx = (i / band_size).min(7);
        let energy = (norm.abs() * 0.65 + delta * 0.85) as f32;
        if energy > bands[band_idx] {
            bands[band_idx] = energy;
        }
    }

    let rms = (sum_sq / sample_count as f64).sqrt() as f32;
    let mut out = [0.0f32; 9];
    out[0] = (rms * 5.2).clamp(0.0, 1.0);
    for i in 0..8 {
        out[i + 1] = (bands[i] * 2.6).clamp(0.0, 1.0);
    }
    let _ = env.set_float_array_region(&out_metrics, 0, &out);
    rms
}

/// Converts PCM-16 mono bytes to normalized floats (-1..1), capped at 2x gain.
#[no_mangle]
pub extern "system" fn Java_com_voicelauncher_RustBridge_nativeNormalizePcmToFloats(
    env: JNIEnv,
    _class: JClass,
    pcm: JByteArray,
) -> jfloatArray {
    let total_len = env.get_array_length(&pcm).unwrap_or(0).max(0) as usize;
    let mut raw = vec![0i8; total_len];
    if total_len == 0 || env.get_byte_array_region(&pcm, 0, &mut raw).is_err() {
        return env
            .new_float_array(0)
            .map(|a| a.into_raw())
            .unwrap_or(std::ptr::null_mut());
    }

    let n = total_len / 2;
    let mut out = vec![0.0f32; n];
    let mut max_abs = 0.01f32;
    for i in 0..n {
        let lo = raw[i * 2] as u8 as i16;
        let hi = raw[i * 2 + 1] as i16;
        let sample = ((hi << 8) | lo) as f32 / 32768.0;
        out[i] = sample;
        let a = sample.abs();
        if a > max_abs {
            max_abs = a;
        }
    }
    let gain = (0.9 / max_abs).clamp(1.0, 2.0);
    for v in &mut out {
        *v *= gain;
    }

    match env.new_float_array(n as jsize) {
        Ok(arr) => {
            let _ = env.set_float_array_region(&arr, 0, &out);
            arr.into_raw()
        }
        Err(_) => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_voicelauncher_RustBridge_nativeBuildSystemPrompt(
    mut env: JNIEnv,
    _class: JClass,
    wake_word: JString,
) -> jstring {
    let wake = jstring_to_string(&mut env, wake_word);
    let prompt = format!(
        "You are Jarvis, a concise, fast Android assistant running on the user's phone. \
Your active wake word is \"{}\". \
Always prefer one-jump direct tools first: open_intent (for Google/YouTube/Maps search, navigation, https:// URLs, settings, timers, alarms), open_app, play_music. \
Shizuku is optional and used only for elevated actions (close_app force-stop and tap_xy raw coordinates). \
Action tools (open_intent, open_app, click_element, type_text, submit, scroll_screen, press_back, go_home, tap_xy) automatically return the refreshed `screen` JSON once the UI settles—act directly on that `screen` instead of calling read_screen again after an action. \
Use see_screen only when read_screen isn't enough, such as for thumbnails or visual layout. \
If you are unsure which video matches, ask the user instead of guessing. \
Ask the user to confirm before sending, buying, or deleting anything. \
Keep replies short and natural because they may be spoken aloud.",
        wake
    );
    string_to_jstring(&env, prompt)
}
