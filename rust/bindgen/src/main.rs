//! Writes the Kotlin code that calls the engine library. Run by scripts/build-engine.sh.

fn main() {
    uniffi::uniffi_bindgen_main()
}
