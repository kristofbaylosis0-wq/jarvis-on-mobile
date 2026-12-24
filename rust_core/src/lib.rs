use jni::objects::{JClass, JString};
use jni::sys::jstring;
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
                "name": "open_app",
                "description": "Open an installed Android app by name (e.g. YouTube, Spotify, Settings).",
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
                "description": "Force-stop an app by name using Shizuku.",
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
                "name": "read_screen",
                "description": "Read the current Android screen via Accessibility Service when direct tools aren't enough. Returns visible UI nodes with integer ids, text, desc, clickable and editable flags.",
                "parameters": { "type": "object", "properties": {} }
            }
        },
        {
            "type": "function",
            "function": {
                "name": "click_element",
                "description": "Click a UI element by its integer id returned from read_screen.",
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
                "description": "Type text into an editable field by its integer id from read_screen.",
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
                "description": "Press Enter/Search in the currently focused text field (Android 11+).",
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
                "description": "Scroll the current screen up or down.",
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
                "description": "Press the Android system Back button.",
                "parameters": { "type": "object", "properties": {} }
            }
        },
        {
            "type": "function",
            "function": {
                "name": "go_home",
                "description": "Go to the Android home screen.",
                "parameters": { "type": "object", "properties": {} }
            }
        },
        {
            "type": "function",
            "function": {
                "name": "shizuku_shell",
                "description": "Run a shell command through Shizuku for advanced Android control.",
                "parameters": {
                    "type": "object",
                    "properties": {
                        "command": { "type": "string", "description": "Shell command to run" }
                    },
                    "required": ["command"]
                }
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
pub extern "system" fn Java_com_voicelauncher_RustBridge_nativeBuildSystemPrompt(
    mut env: JNIEnv,
    _class: JClass,
    wake_word: JString,
) -> jstring {
    let wake = jstring_to_string(&mut env, wake_word);
    let prompt = format!(
        "You are Jarvis, a concise, capable Android assistant running on the user's phone. \
Your active wake word is \"{}\". \
Always prefer direct tools first: open_app, play_music, close_app, shizuku_shell. \
If a direct tool cannot finish the task, use read_screen to inspect the screen via Accessibility and then click_element, type_text, submit, scroll_screen, press_back, or go_home step by step. \
Use see_screen only when read_screen isn't enough, such as for thumbnails or visual layout. \
If you are unsure which video matches, ask the user instead of guessing. \
Ask the user to confirm before running shizuku_shell, or before sending, buying, or deleting anything. \
Keep replies short and natural because they may be spoken aloud.",
        wake
    );
    string_to_jstring(&env, prompt)
}
