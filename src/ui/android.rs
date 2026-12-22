//! What the Java side (`PlaybackService`: the notification, the lock screen) shows of the
//! player and asks of it, while the app is out of sight as much as in it.
// ponytail: through two files in the app's own folder, looked at five times a second
// (`media.state` out, `media.command` in), as the sign-in page is. JNI calls both ways if
// the delay is ever felt; a command written while this reads the file can be lost.

use std::cell::RefCell;
use std::time::Instant;

thread_local! {
    /// When the files were last looked at, and the state last written.
    static LAST: RefCell<(Option<Instant>, String)> = const { RefCell::new((None, String::new())) };
}

fn one_line(s: &str) -> String {
    s.replace(['\n', '\r'], " ")
}

impl super::App {
    pub(super) fn android_bridge(&mut self) {
        let due = LAST.with_borrow_mut(|l| {
            let now = Instant::now();
            if l.0.is_some_and(|t| now.duration_since(t).as_millis() < 200) {
                return false;
            }
            l.0 = Some(now);
            true
        });
        if !due {
            return;
        }
        let dir = crate::data_dir();
        let commands = dir.join("media.command");
        if let Ok(text) = std::fs::read_to_string(&commands) {
            let _ = std::fs::remove_file(&commands);
            for line in text.lines() {
                match line {
                    "toggle" => self.toggle(),
                    "next" => self.next(),
                    "prev" => self.prev(),
                    _ => {}
                }
            }
        }
        // The title, the artists, playing or not, the length in seconds, the cover's address.
        let state = self.current().map_or_else(String::new, |t| {
            format!("{}\n{}\n{}\n{}\n{}\n", one_line(&t.title), one_line(&t.artist_line()), u8::from(self.playing()), t.duration.unwrap_or(0), t.thumbs.last().map_or("", |t| t.url.as_str()))
        });
        if LAST.with_borrow(|l| l.1 != state) {
            // Beside its place and moved there, so it's never read half written.
            let tmp = dir.join("media.state.tmp");
            if std::fs::write(&tmp, &state).and_then(|()| std::fs::rename(&tmp, dir.join("media.state"))).is_ok() {
                LAST.with_borrow_mut(|l| l.1 = state);
            }
        }
    }
}
