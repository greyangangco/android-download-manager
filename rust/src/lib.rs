//! The smallest bridge that lets an Android app drive Prism's download engine: one fixed test
//! download, with progress saved to disk so it can resume after a pause or after the app closes.
#![cfg(target_os = "android")]

use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Mutex, MutexGuard, OnceLock};
use std::time::Duration;

use jni::EnvUnowned;
use jni::errors::{Error as JniError, ThrowRuntimeExAndDefault};
use jni::objects::{JObject, JString};
use prism_engine::{
    ChecksumAlgo, ConflictPolicy, DownloadEvent, DownloadHandle, DownloadRequest, Engine,
    EngineConfig, EngineError, ExpectedChecksum, ResumeState, Url,
};
use serde_json::json;
use tokio::runtime::Runtime;

const TEST_URL: &str = "https://github.com/FortoGraphy/prism-download-manager/releases/download/v1.4.3/Prism_1.4.3_amd64.AppImage";
const TEST_SHA256: &str = "8cdf74ad03c975d1dcc271be703744dfc2fbe863c3e693295a41919d1700a277";
const CONNECTIONS: u8 = 8;

struct App {
    runtime: Runtime,
    engine: Engine,
    session: Mutex<Session>,
}

#[derive(Default)]
struct Session {
    handle: Option<DownloadHandle>,
    resumed_from: u64,
    note: String,
}

fn app() -> &'static App {
    static APP: OnceLock<App> = OnceLock::new();
    APP.get_or_init(|| {
        let runtime = tokio::runtime::Builder::new_multi_thread()
            .worker_threads(4)
            .enable_all()
            .build()
            .expect("start the async runtime");
        App {
            runtime,
            engine: Engine::new(EngineConfig::default()),
            session: Mutex::new(Session::default()),
        }
    })
}

fn session() -> MutexGuard<'static, Session> {
    app().session.lock().expect("session lock")
}

fn is_running(session: &Session) -> bool {
    session.handle.as_ref().is_some_and(|h| !h.is_finished())
}

fn progress_file(dir: &Path) -> PathBuf {
    dir.join("progress.json")
}

/// Replaces the progress file in one step, so closing the app midway cannot leave half a file.
fn save_progress(dir: &Path, state: &ResumeState) -> std::io::Result<()> {
    let temporary = dir.join("progress.json.new");
    fs::write(&temporary, state.to_json())?;
    fs::rename(temporary, progress_file(dir))
}

fn start(dir: PathBuf) {
    let mut session = session();
    if is_running(&session) {
        return;
    }

    let mut request = DownloadRequest::new(Url::parse(TEST_URL).expect("valid test URL"), &dir);
    request.connections = CONNECTIONS;
    request.destination.file_name = Some("test-download.bin".into());
    request.destination.conflict = ConflictPolicy::Overwrite;
    request.checksum = Some(ExpectedChecksum {
        algo: ChecksumAlgo::Sha256,
        hex: TEST_SHA256.into(),
    });

    let resume = fs::read_to_string(progress_file(&dir))
        .ok()
        .and_then(|saved| ResumeState::from_json(&saved).ok());
    let resumed_from = resume.as_ref().map_or(0, ResumeState::downloaded);

    let app = app();
    let _runtime = app.runtime.enter();
    let handle = app.engine.start(request, resume, Vec::new());
    app.runtime.spawn(follow(handle.clone(), dir));
    *session = Session {
        handle: Some(handle),
        resumed_from,
        note: String::new(),
    };
}

/// Saves progress every two seconds until the download stops, then records how it ended.
async fn follow(handle: DownloadHandle, dir: PathBuf) {
    let mut events = handle.events();
    let mut save = tokio::time::interval(Duration::from_secs(2));
    let result = loop {
        tokio::select! {
            result = handle.wait() => break result,
            _ = save.tick() => {
                if let Some(state) = handle.checkpoint().await
                    && let Err(e) = save_progress(&dir, &state)
                {
                    session().note = format!("Could not save progress: {e}");
                }
            }
            event = events.recv() => {
                if let Ok(DownloadEvent::Restarted { reason }) = event {
                    let mut session = session();
                    session.resumed_from = 0;
                    session.note = format!("Started again from zero: {reason}");
                }
            }
        }
    };

    match result {
        Ok(done) => {
            let _ = fs::remove_file(progress_file(&dir));
            session().note = format!(
                "Finished in {:.1} s. This run fetched {:.1} MB, on average {:.1} MB/s.",
                done.elapsed.as_secs_f64(),
                done.transferred as f64 / 1e6,
                done.average_speed() as f64 / 1e6,
            );
        }
        Err(error) => {
            if let Some(state) = handle.resume_state()
                && let Err(e) = save_progress(&dir, &state)
            {
                session().note = format!("Could not save progress: {e}");
            } else if error != EngineError::Paused {
                session().note = format!("Error: {error}");
            }
        }
    }
}

fn status() -> String {
    let session = session();
    let snapshot = session.handle.as_ref().map(DownloadHandle::snapshot);
    let snapshot = snapshot.as_ref();
    json!({
        "state": snapshot.map_or(json!("not started"), |s| json!(s.state)),
        "running": is_running(&session),
        "downloaded": snapshot.map_or(0, |s| s.downloaded),
        "total": snapshot.and_then(|s| s.total).unwrap_or(0),
        "speed": snapshot.map_or(0, |s| s.speed),
        "connections": snapshot.map_or(0, |s| s.active_connections),
        "path": snapshot
            .and_then(|s| s.path.as_ref())
            .map_or(String::new(), |p| p.to_string_lossy().into_owned()),
        "resumed_from": session.resumed_from,
        "expected_sha256": TEST_SHA256,
        "note": session.note,
    })
    .to_string()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_greyangangco_enginetest_NativeEngine_setup<'local>(
    mut env: EnvUnowned<'local>,
    _this: JObject<'local>,
    context: JObject<'local>,
) {
    env.with_env(|env| -> Result<(), JniError> {
        rustls_platform_verifier::android::init_with_env(env, context)
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_greyangangco_enginetest_NativeEngine_start<'local>(
    mut env: EnvUnowned<'local>,
    _this: JObject<'local>,
    dir: JString<'local>,
) {
    env.with_env(|env| -> Result<(), JniError> {
        start(PathBuf::from(dir.try_to_string(env)?));
        Ok(())
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_greyangangco_enginetest_NativeEngine_pause<'local>(
    mut env: EnvUnowned<'local>,
    _this: JObject<'local>,
) {
    env.with_env(|_env| -> Result<(), JniError> {
        if let Some(handle) = &session().handle {
            handle.request_pause();
        }
        Ok(())
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_greyangangco_enginetest_NativeEngine_reset<'local>(
    mut env: EnvUnowned<'local>,
    _this: JObject<'local>,
) {
    env.with_env(|_env| -> Result<(), JniError> {
        let mut session = session();
        if !is_running(&session) {
            *session = Session::default();
        }
        Ok(())
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_greyangangco_enginetest_NativeEngine_status<'local>(
    mut env: EnvUnowned<'local>,
    _this: JObject<'local>,
) -> JString<'local> {
    env.with_env(|env| -> Result<JString<'local>, JniError> { env.new_string(status()) })
        .resolve::<ThrowRuntimeExAndDefault>()
}
