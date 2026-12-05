#!/usr/bin/env bash
#
# Builds the REAL Aether engine (vendored at native/aether, core 2.4.0) for
# every ABI this app ships, and installs it into app/src/main/jniLibs/<abi>/:
#
#   libaether.so       <- the engine, cross-compiled from Rust with cargo-ndk.
#                         A standalone executable: opens its own local SOCKS5
#                         listener (127.0.0.1:1819) and tunnels it into
#                         Cloudflare WARP (WireGuard / MASQUE, with gateway
#                         scanning). The app spawns it as a child process and
#                         feeds it from the Xray core's socks outbound.
#   libc++_shared.so   <- BoringSSL (quiche's boring crate) needs the NDK's
#                         shared C++ runtime; not an Android system library.
#
# This build ships WITHOUT the `tor` cargo feature: the NPV app integrates the
# engine's WARP core (that IS the Aether engine), not the app's Tor/Psiphon
# modes, which would need two more native pieces (psiphon-tunnel-core, lyrebird).
#
# Requires: ANDROID_NDK_HOME, rustup android targets, cargo-ndk, python3, cmake.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
AETHER_SRC="${PROJECT_DIR}/native/aether"
CRATE="${AETHER_SRC}/aether"
JNI_DIR="${PROJECT_DIR}/app/src/main/jniLibs"

API="${ANDROID_API:-26}"
ABIS=("arm64-v8a" "armeabi-v7a" "x86_64" "x86")

if [ -z "${ANDROID_NDK_HOME:-}" ] || [ ! -d "${ANDROID_NDK_HOME}" ]; then
  echo "ERROR: ANDROID_NDK_HOME is not set or does not exist." >&2
  exit 1
fi

NDK_TOOLCHAIN=""
for host in linux-x86_64 darwin-x86_64; do
  if [ -d "${ANDROID_NDK_HOME}/toolchains/llvm/prebuilt/${host}/bin" ]; then
    NDK_TOOLCHAIN="${ANDROID_NDK_HOME}/toolchains/llvm/prebuilt/${host}/bin"
    break
  fi
done
if [ -z "${NDK_TOOLCHAIN}" ]; then
  echo "ERROR: could not find the NDK LLVM toolchain under ${ANDROID_NDK_HOME}" >&2
  exit 1
fi
echo "==> NDK toolchain: ${NDK_TOOLCHAIN}"

if [ ! -f "${CRATE}/Cargo.toml" ]; then
  echo "ERROR: vendored engine crate missing at ${CRATE}" >&2
  exit 1
fi
echo "==> vendored engine core $(cat "${AETHER_SRC}/CORE_VERSION" 2>/dev/null || echo '?')"

ndk_sysroot_triple() {
  case "$1" in
    arm64-v8a)   echo "aarch64-linux-android" ;;
    armeabi-v7a) echo "arm-linux-androideabi" ;;
    x86_64)      echo "x86_64-linux-android" ;;
    x86)         echo "i686-linux-android" ;;
    *) return 1 ;;
  esac
}

abi_target_dir() {
  case "$1" in
    arm64-v8a)   echo "aarch64-linux-android" ;;
    armeabi-v7a) echo "armv7-linux-androideabi" ;;
    x86_64)      echo "x86_64-linux-android" ;;
    x86)         echo "i686-linux-android" ;;
  esac
}

# Security version floors from the upstream project (lockfile-only bumps).
python3 "${SCRIPT_DIR}/patch-engine-dependencies.py" "${CRATE}"

export CARGO_TARGET_DIR="${AETHER_SRC}/target"

# Never let a previous run's engine survive into this APK.
for abi in "${ABIS[@]}"; do
  rm -f "${JNI_DIR}/${abi}/libaether.so" "${JNI_DIR}/${abi}/libc++_shared.so"
done

package_engine_runtime_deps() {
  local abi="$1" so="$2" needed dep triple src
  needed="$("${NDK_TOOLCHAIN}/llvm-readelf" -d "${so}" 2>/dev/null \
    | sed -n 's/.*Shared library: \[\([^]]*\)\].*/\1/p')"
  if [ -z "${needed}" ]; then
    echo "ERROR: [${abi}] could not read the dynamic section of libaether.so." >&2
    exit 1
  fi
  while IFS= read -r dep; do
    [ -n "${dep}" ] || continue
    case "${dep}" in
      libc.so|libdl.so|liblog.so|libm.so|libandroid.so|libz.so) ;;
      libc++_shared.so)
        triple="$(ndk_sysroot_triple "${abi}")" || {
          echo "ERROR: [${abi}] no NDK sysroot triple known for this ABI." >&2; exit 1; }
        src="${NDK_TOOLCHAIN}/../sysroot/usr/lib/${triple}/libc++_shared.so"
        if [ ! -f "${src}" ]; then
          echo "ERROR: [${abi}] libaether.so needs libc++_shared.so but the NDK has none at ${src}" >&2
          exit 1
        fi
        cp "${src}" "${JNI_DIR}/${abi}/libc++_shared.so"
        chmod 644 "${JNI_DIR}/${abi}/libc++_shared.so"
        echo "    [${abi}] packaged engine dependency: libc++_shared.so"
        ;;
      *)
        if [ -f "${JNI_DIR}/${abi}/${dep}" ]; then
          echo "    [${abi}] engine dependency already packaged: ${dep}"
        else
          echo "ERROR: [${abi}] libaether.so needs ${dep}, which is neither an Android system" >&2
          echo "       library nor packaged in jniLibs. Refusing to ship it." >&2
          exit 1
        fi
        ;;
    esac
  done <<< "${needed}"
}

built_abis=()
for abi in "${ABIS[@]}"; do
  triple_dir="$(abi_target_dir "${abi}")"
  echo "==> [aether] building for ${abi} (${triple_dir}, API ${API})"
  if ! ( cd "${CRATE}" && ANDROID_NDK_ROOT="${ANDROID_NDK_HOME}" \
        cargo ndk -t "${abi}" --platform "${API}" build --release --locked ); then
    echo "WARNING: [aether] build FAILED for ${abi}; this ABI will ship without the engine." >&2
    continue
  fi
  reldir="${CARGO_TARGET_DIR}/${triple_dir}/release"
  artifact="${reldir}/aether"
  if [ ! -f "${artifact}" ]; then
    artifact="$(find "${reldir}" -maxdepth 1 -type f -perm -u+x \
      ! -name '*.so' ! -name '*.d' ! -name '*.rlib' ! -name '*.rmeta' \
      2>/dev/null | head -n1)"
  fi
  if [ -z "${artifact}" ] || [ ! -f "${artifact}" ]; then
    echo "ERROR: could not locate a built Aether executable in ${reldir}" >&2
    exit 1
  fi
  mkdir -p "${JNI_DIR}/${abi}"
  cp "${artifact}" "${JNI_DIR}/${abi}/libaether.so"
  "${NDK_TOOLCHAIN}/llvm-strip" "${JNI_DIR}/${abi}/libaether.so" 2>/dev/null || true
  package_engine_runtime_deps "${abi}" "${JNI_DIR}/${abi}/libaether.so"
  echo "    installed libaether.so for ${abi} ($(du -h "${JNI_DIR}/${abi}/libaether.so" | cut -f1))"
  built_abis+=("${abi}")
done

if [ "${#built_abis[@]}" -eq 0 ]; then
  echo "ERROR: the engine failed to build for every ABI." >&2
  exit 1
fi
echo "==> Aether engine built for: ${built_abis[*]}"
# Prove the engine really is the WARP core, not an empty stub.
probe="$(ls "${JNI_DIR}/arm64-v8a/libaether.so" 2>/dev/null || true)"
if [ -n "${probe}" ]; then
  if strings -a "${probe}" 2>/dev/null | grep -- '--bind' >/dev/null; then
    echo "    engine CLI verified in the binary (--bind present)."
  else
    echo "ERROR: ${probe} does not look like the Aether engine (no --bind flag)." >&2
    exit 1
  fi
fi
echo "aether engine ready"
