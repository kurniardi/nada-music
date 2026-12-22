//! Android stand-in for the `rfd` crate, which has no Android backend. It has the
//! part of rfd's API this app calls, so the call sites stay as they are.
//!
//! Opening goes through Android's own picker, which the Java side shows (`MainActivity`):
//! asked for and answered through two files in the app's folder, as the sign-in page is.
//! A picked file is a copy in the app's cache, a picked folder one on the first storage.
// ponytail: saving shows no dialog: the file goes to the Download folder under the name
// the app suggests. `ACTION_CREATE_DOCUMENT` gives no path to write to; saving through it
// means the Java side copying the file once it's written.
#![allow(dead_code)]

use std::path::{Path, PathBuf};

const DOWNLOAD: &str = "/storage/emulated/0/Download";

#[derive(Default)]
pub struct FileDialog {
    file_name: String,
}

/// Blocks until the picker closes: call it off the UI thread, as on the desktop.
fn ask(kind: &str) -> Option<Vec<PathBuf>> {
    let dir = crate::data_dir();
    let (request, result) = (dir.join("pick.request"), dir.join("pick.result"));
    let _ = std::fs::remove_file(&result);
    std::fs::write(&request, kind).ok()?;
    let text = loop {
        std::thread::sleep(std::time::Duration::from_millis(300));
        if let Ok(t) = std::fs::read_to_string(&result) {
            let _ = std::fs::remove_file(&result);
            break t;
        }
    };
    let paths: Vec<PathBuf> = text.lines().filter(|l| !l.is_empty()).map(PathBuf::from).collect();
    (!paths.is_empty()).then_some(paths)
}

impl FileDialog {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn set_title(self, _title: impl Into<String>) -> Self {
        self
    }

    pub fn set_directory(self, _dir: impl AsRef<Path>) -> Self {
        self
    }

    pub fn set_file_name(mut self, name: impl Into<String>) -> Self {
        self.file_name = name.into();
        self
    }

    pub fn add_filter(self, _name: impl Into<String>, _extensions: &[impl ToString]) -> Self {
        self
    }

    pub fn pick_folder(self) -> Option<PathBuf> {
        ask("folder")?.into_iter().next()
    }

    pub fn pick_file(self) -> Option<PathBuf> {
        ask("file")?.into_iter().next()
    }

    pub fn pick_files(self) -> Option<Vec<PathBuf>> {
        ask("files")
    }

    pub fn save_file(self) -> Option<PathBuf> {
        let name = if self.file_name.is_empty() { "export".to_owned() } else { self.file_name };
        std::fs::create_dir_all(DOWNLOAD).ok()?;
        let path = Path::new(DOWNLOAD).join(&name);
        // Never over a file that's there: "name (2).ext", and so on.
        let (stem, ext) = (path.file_stem()?.to_string_lossy().into_owned(), path.extension().map(|e| e.to_string_lossy().into_owned()));
        (1..1000)
            .map(|n| match (n, &ext) {
                (1, _) => path.clone(),
                (n, Some(e)) => path.with_file_name(format!("{stem} ({n}).{e}")),
                (n, None) => path.with_file_name(format!("{stem} ({n})")),
            })
            .find(|p| !p.exists())
    }
}

pub enum MessageLevel {
    Error,
}

pub enum MessageButtons {
    Ok,
}

#[derive(Default)]
pub struct MessageDialog {
    title: String,
    description: String,
}

impl MessageDialog {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn set_level(self, _level: MessageLevel) -> Self {
        self
    }

    pub fn set_title(mut self, title: impl Into<String>) -> Self {
        self.title = title.into();
        self
    }

    pub fn set_description(mut self, description: impl Into<String>) -> Self {
        self.description = description.into();
        self
    }

    pub fn set_buttons(self, _buttons: MessageButtons) -> Self {
        self
    }

    /// Only shown when the app can't start, with no window to show it in: it goes to the log.
    pub fn show(self) {
        log::error!("{}: {}", self.title, self.description);
    }
}
