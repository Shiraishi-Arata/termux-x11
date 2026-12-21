//! Runtime directory handling for the Wayland socket.
//!
//! The compositor never places its socket in a shared, world-writable
//! directory. It creates a private subdirectory (`termux-wayland`) below
//! `XDG_RUNTIME_DIR`, forces mode `0700`, verifies ownership, and binds the
//! Wayland socket inside it. Chroot setups make the *same absolute path*
//! visible inside the container with a bind mount (see docs).

use std::fs;
use std::io;
use std::os::unix::fs::{MetadataExt, PermissionsExt};
use std::path::{Path, PathBuf};

/// Name of the private subdirectory created below the runtime base.
/// Matches the Termux:Compositor host path the launchers already bind-mount.
pub const RUNTIME_SUBDIR: &str = "wayland-runtime";

/// Default Wayland socket name inside the runtime directory.
pub const DEFAULT_SOCKET_NAME: &str = "wayland-0";

#[derive(Debug)]
pub enum RuntimeError {
    Io(io::Error),
    NotADirectory(PathBuf),
    NotOwnedByUser {
        path: PathBuf,
        uid: u32,
        expected: u32,
    },
    NotAbsolute(PathBuf),
    InvalidSocketName(String),
}

impl std::fmt::Display for RuntimeError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::Io(error) => write!(f, "runtime directory I/O failed: {error}"),
            Self::NotADirectory(path) => write!(f, "{} is not a directory", path.display()),
            Self::NotOwnedByUser {
                path,
                uid,
                expected,
            } => write!(
                f,
                "{} is owned by uid {uid}, expected {expected}",
                path.display()
            ),
            Self::NotAbsolute(path) => {
                write!(f, "runtime directory {} is not absolute", path.display())
            }
            Self::InvalidSocketName(name) => write!(f, "invalid Wayland socket name {name:?}"),
        }
    }
}

impl std::error::Error for RuntimeError {}

impl From<io::Error> for RuntimeError {
    fn from(error: io::Error) -> Self {
        Self::Io(error)
    }
}

/// Validates a Wayland socket name.
///
/// Only a single path component of `[A-Za-z0-9._-]` is accepted so a display
/// name can never escape the runtime directory.
pub fn validate_socket_name(name: &str) -> Result<(), RuntimeError> {
    let valid = !name.is_empty()
        && name != "."
        && name != ".."
        && name
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || matches!(b, b'.' | b'_' | b'-'));
    if valid {
        Ok(())
    } else {
        Err(RuntimeError::InvalidSocketName(name.to_string()))
    }
}

/// Creates (if needed) and validates the private runtime directory.
///
/// `base` is normally `XDG_RUNTIME_DIR` (Termux: `$PREFIX/tmp`). The returned
/// directory is `<base>/termux-wayland` with mode `0700`.
pub fn prepare_runtime_dir(base: &Path) -> Result<PathBuf, RuntimeError> {
    if !base.is_absolute() {
        return Err(RuntimeError::NotAbsolute(base.to_path_buf()));
    }
    fs::create_dir_all(base)?;
    let dir = base.join(RUNTIME_SUBDIR);
    match fs::symlink_metadata(&dir) {
        Ok(meta) if !meta.is_dir() => return Err(RuntimeError::NotADirectory(dir)),
        Ok(_) => {}
        Err(error) if error.kind() == io::ErrorKind::NotFound => {
            fs::create_dir(&dir)?;
        }
        Err(error) => return Err(error.into()),
    }

    // Refuse to follow a symlink planted in a shared directory: check the
    // path itself, then operate on the canonical target.
    let meta = fs::symlink_metadata(&dir)?;
    if meta.file_type().is_symlink() {
        return Err(RuntimeError::NotADirectory(dir));
    }
    let uid = effective_uid();
    // Root is allowed to adopt a directory another uid created (the session
    // host runs as root on rooted devices, the display app owns the cache).
    if uid != 0 && meta.uid() != uid {
        return Err(RuntimeError::NotOwnedByUser {
            path: dir,
            uid: meta.uid(),
            expected: uid,
        });
    }

    fs::set_permissions(&dir, fs::Permissions::from_mode(0o700))?;
    let mode = fs::metadata(&dir)?.permissions().mode() & 0o777;
    if mode != 0o700 {
        return Err(RuntimeError::Io(io::Error::new(
            io::ErrorKind::PermissionDenied,
            format!(
                "could not set {} to mode 0700 (mode is {mode:o})",
                dir.display()
            ),
        )));
    }
    Ok(dir)
}

/// Absolute socket path for `name` inside a prepared runtime directory.
pub fn socket_path(runtime_dir: &Path, name: &str) -> Result<PathBuf, RuntimeError> {
    validate_socket_name(name)?;
    Ok(runtime_dir.join(name))
}

fn effective_uid() -> u32 {
    // SAFETY: geteuid has no preconditions and cannot fail.
    unsafe { libc::geteuid() }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::os::unix::fs::symlink;

    fn tempdir(name: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!(
            "termux-wayland-runtime-{name}-{}",
            std::process::id()
        ));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn creates_private_directory() {
        let base = tempdir("create");
        let dir = prepare_runtime_dir(&base).unwrap();
        assert_eq!(dir, base.join(RUNTIME_SUBDIR));
        let mode = fs::metadata(&dir).unwrap().permissions().mode() & 0o777;
        assert_eq!(mode, 0o700);
        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn tightens_existing_permissions() {
        let base = tempdir("tighten");
        let dir = base.join(RUNTIME_SUBDIR);
        fs::create_dir(&dir).unwrap();
        fs::set_permissions(&dir, fs::Permissions::from_mode(0o755)).unwrap();
        let dir = prepare_runtime_dir(&base).unwrap();
        let mode = fs::metadata(&dir).unwrap().permissions().mode() & 0o777;
        assert_eq!(mode, 0o700);
        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn rejects_symlink() {
        let base = tempdir("symlink");
        let elsewhere = base.join("elsewhere");
        fs::create_dir(&elsewhere).unwrap();
        symlink(&elsewhere, base.join(RUNTIME_SUBDIR)).unwrap();
        assert!(matches!(
            prepare_runtime_dir(&base),
            Err(RuntimeError::NotADirectory(_))
        ));
        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn rejects_relative_base() {
        assert!(matches!(
            prepare_runtime_dir(Path::new("relative/tmp")),
            Err(RuntimeError::NotAbsolute(_))
        ));
    }

    #[test]
    fn validates_socket_names() {
        assert!(validate_socket_name("wayland-0").is_ok());
        assert!(validate_socket_name("wayland-32").is_ok());
        assert!(validate_socket_name("custom.socket_1").is_ok());
        for bad in ["", ".", "..", "../escape", "a/b", "a b"] {
            assert!(validate_socket_name(bad).is_err(), "{bad:?} accepted");
        }
        let dir = Path::new("/tmp/runtime");
        assert_eq!(
            socket_path(dir, "wayland-0").unwrap(),
            Path::new("/tmp/runtime/wayland-0")
        );
        assert!(socket_path(dir, "../wayland-0").is_err());
    }
}
