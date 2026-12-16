use std::{env, process::Command};
fn run(c: &mut Command) {
    assert!(c.status().expect("native media build").success(), "{c:?}");
}
fn main() {
    let dir = env::var("OUT_DIR").unwrap();
    for path in ["native", "../moonlight/src/main/cpp"] {
        println!("cargo:rerun-if-changed={path}");
    }
    run(Command::new("cmake").args(["-S", "native", "-B", &dir, "-DCMAKE_BUILD_TYPE=Release"]));
    run(Command::new("cmake").args(["--build", &dir, "--parallel", "6"]));
    let obj = format!("{dir}/Open.o");
    run(Command::new("swiftc").args([
        "-module-cache-path",
        &format!("{dir}/swift-cache"),
        "-O",
        "-parse-as-library",
        "-emit-object",
        "native/Open.swift",
        "-o",
        &obj,
    ]));
    println!("cargo:rustc-link-arg={obj}");
    println!("cargo:rustc-link-search=native={dir}");
    println!("cargo:rustc-link-search=native={dir}/opus");
    println!("cargo:rustc-link-search=native=/usr/lib/swift");
    println!("cargo:rustc-link-lib=static=xdmedia");
    println!("cargo:rustc-link-lib=static=opus");
}
