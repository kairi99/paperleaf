# Source from Bash: source tools/env.sh. Safe to source repeatedly, from any folder.
# Set these before sourcing: JAVA_HOME (a JDK 21 folder) and ANDROID_HOME (the Android SDK folder).
# Optional: SCANNER_BUILD_TOOLS (build-tools version to put on PATH, default 37.0.0).
export JAVA_HOME="${JAVA_HOME:?set JAVA_HOME to a JDK 21 folder}"
export ANDROID_HOME="${ANDROID_HOME:?set ANDROID_HOME to the Android SDK folder}"
export SCANNER_BUILD_TOOLS="${SCANNER_BUILD_TOOLS:-37.0.0}"
for _d in "$JAVA_HOME/bin" "$ANDROID_HOME/cmdline-tools/latest/bin" "$ANDROID_HOME/platform-tools" ${SCANNER_BUILD_TOOLS:+"$ANDROID_HOME/build-tools/$SCANNER_BUILD_TOOLS"}; do
  case ":$PATH:" in *":$_d:"*) ;; *) PATH="$_d:$PATH" ;; esac
done
unset _d
export PATH
