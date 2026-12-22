#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

// The app is a library so that Android, which loads one rather than running a program,
// builds the same code: see `android_main` in lib.rs.
fn main() -> eframe::Result {
    ytm_rs::main()
}
