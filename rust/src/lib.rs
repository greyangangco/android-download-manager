//! Lets the Android app run one download at a time with Prism's engine. It remembers nothing:
//! the app keeps the list of downloads and the data needed to resume them.
#![cfg(target_os = "android")]

use std::fmt;
use std::sync::{Arc, OnceLock};
use std::time::Duration;

use jni::EnvUnowned;
use jni::errors::{Error as JniError, ThrowRuntimeExAndDefault};
use jni::objects::JObject;
use prism_engine::{
    DownloadHandle, DownloadRequest, Engine, EngineConfig, EngineError, ResumeState, Url,
};
use tokio::runtime::Runtime;

uniffi::setup_scaffolding!();

struct Shared {
    runtime: Runtime,
    engine: Engine,
}

fn shared() -> &'static Shared {
    static SHARED: OnceLock<Shared> = OnceLock::new();
    SHARED.get_or_init(|| Shared {
        runtime: tokio::runtime::Builder::new_multi_thread()
            .worker_threads(4)
            .enable_all()
            .build()
            .expect("start the async runtime"),
        engine: Engine::new(EngineConfig::default()),
    })
}

/// The link is not one the engine can download.
#[derive(Debug, uniffi::Error)]
#[uniffi(flat_error)]
pub enum LinkError {
    Unsupported,
}

impl fmt::Display for LinkError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str("This is not a web link the app can download.")
    }
}

impl std::error::Error for LinkError {}

#[derive(uniffi::Record)]
pub struct Progress {
    pub downloaded: u64,
    pub total: Option<u64>,
    /// Bytes per second.
    pub speed: u64,
    pub connections: u32,
    pub file_name: Option<String>,
}

/// How a download stopped.
#[derive(uniffi::Enum)]
pub enum Outcome {
    Finished { path: String },
    Paused,
    Failed { reason: String, can_retry: bool },
}

#[derive(uniffi::Object)]
pub struct ActiveDownload {
    handle: DownloadHandle,
}

/// Starts downloading `link` into `folder`. With `resume_data` from an earlier run it continues
/// from there; if that data no longer fits, the download starts again from zero.
#[uniffi::export]
pub fn start_download(
    link: String,
    folder: String,
    connections: u8,
    resume_data: Option<String>,
) -> Result<Arc<ActiveDownload>, LinkError> {
    let url = Url::parse(link.trim()).map_err(|_| LinkError::Unsupported)?;
    if !matches!(url.scheme(), "http" | "https") {
        return Err(LinkError::Unsupported);
    }
    let mut request = DownloadRequest::new(url, folder);
    request.connections = connections;
    // Expired and sign-in links often answer with a web page; report that instead of saving it.
    let path = request.url.path().to_ascii_lowercase();
    request.expect_file = ![".html", ".htm", ".xhtml"].iter().any(|end| path.ends_with(end));
    let resume = resume_data.and_then(|data| ResumeState::from_json(&data).ok());

    let shared = shared();
    let _runtime = shared.runtime.enter();
    let handle = shared.engine.start(request, resume, Vec::new());
    Ok(Arc::new(ActiveDownload { handle }))
}

#[uniffi::export]
impl ActiveDownload {
    pub fn progress(&self) -> Progress {
        let snapshot = self.handle.snapshot();
        Progress {
            downloaded: snapshot.downloaded,
            total: snapshot.total,
            speed: snapshot.speed,
            connections: snapshot.active_connections,
            file_name: snapshot.file_name,
        }
    }

    /// Asks the download to stop. [`Self::await_outcome`] reports when it has.
    pub fn request_pause(&self) {
        self.handle.request_pause();
    }

    /// Waits up to `millis` for the download to stop; `None` means it is still running.
    pub fn await_outcome(&self, millis: u64) -> Option<Outcome> {
        let limit = Duration::from_millis(millis);
        let result = shared()
            .runtime
            .block_on(async { tokio::time::timeout(limit, self.handle.wait()).await })
            .ok()?;
        Some(match result {
            Ok(done) => Outcome::Finished {
                path: done.path.to_string_lossy().into_owned(),
            },
            Err(EngineError::Paused) => Outcome::Paused,
            Err(error) => Outcome::Failed {
                reason: error.user_message(),
                can_retry: error.is_transient(),
            },
        })
    }

    /// Flushes to disk and returns what is needed to continue from here later.
    pub fn resume_data(&self) -> Option<String> {
        let state = if self.handle.is_finished() {
            self.handle.resume_state()
        } else {
            shared().runtime.block_on(self.handle.checkpoint())
        };
        state.map(|state| state.to_json())
    }
}

/// Gives the HTTPS certificate check access to Android. The app calls it once, at launch.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_greyangangco_enginetest_DownloadApp_setUpHttps<'local>(
    mut env: EnvUnowned<'local>,
    _this: JObject<'local>,
    context: JObject<'local>,
) {
    env.with_env(|env| -> Result<(), JniError> {
        rustls_platform_verifier::android::init_with_env(env, context)
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}
