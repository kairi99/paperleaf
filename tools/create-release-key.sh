#!/usr/bin/env bash
# Paperleaf - create the release signing key and signing.properties.
# Copyright (C) the Paperleaf contributors.
# This program is free software: you can redistribute it and/or modify it under the terms of the
# GNU General Public License as published by the Free Software Foundation, either version 3 of the
# License, or (at your option) any later version. It is distributed WITHOUT ANY WARRANTY.
#
# Run it yourself in your own terminal: tools/create-release-key.sh [target-dir]
set -euo pipefail
umask 077
export LC_ALL=C   # byte-wise ASCII range checks below

dir=${1:-$HOME/.config/paperleaf}
jks=$dir/paperleaf-release.jks
props=$dir/signing.properties
trap 'unset PL_PASS PL_PASS2' EXIT

if [ -e "$jks" ] || [ -e "$props" ]; then
  echo "WARNING: $jks or $props already exists. Nothing was changed." >&2
  echo "Never overwrite a release key: installed copies could no longer be updated." >&2
  exit 1
fi

if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/keytool" ]; then keytool=$JAVA_HOME/bin/keytool
elif command -v keytool >/dev/null 2>&1; then keytool=$(command -v keytool)
elif [ -x "$HOME/.local/share/scanner-toolchain/jdk-21/bin/keytool" ]; then
  keytool=$HOME/.local/share/scanner-toolchain/jdk-21/bin/keytool
else
  echo "keytool not found. Install a JDK or set JAVA_HOME." >&2
  exit 1
fi

IFS= read -r -p "Name shown in the certificate [Paperleaf]. It is PUBLIC and readable inside every APK, so do not use a real name: " name
name=${name:-Paperleaf}
# keytool -dname treats , = + as separators; strip characters that would break it
name=${name//[,=+\\\"<>#;]/ }
name=$(printf '%s' "$name" | sed 's/^[[:space:]]*//; s/[[:space:]]*$//')
name=${name:-Paperleaf}

while :; do
  IFS= read -rs -p "Password (at least 12 characters): " PL_PASS; echo
  IFS= read -rs -p "Repeat password: " PL_PASS2; echo
  if [ "${#PL_PASS}" -lt 12 ]; then echo "Too short, use at least 12 characters." >&2
  elif [[ "$PL_PASS" == " "* ]]; then echo "The password must not start with a space." >&2
  elif [[ "$PL_PASS" =~ [^\ -~] ]]; then echo "Use only plain ASCII characters (letters, digits, symbols, spaces); no accents." >&2
  elif [ "$PL_PASS" != "$PL_PASS2" ]; then echo "The passwords do not match." >&2
  else break; fi
done
unset PL_PASS2

mkdir -p -m 700 "$dir"
dir=$(cd "$dir" && pwd)
jks=$dir/paperleaf-release.jks
props=$dir/signing.properties

export PL_PASS
"$keytool" -genkeypair -keystore "$jks" -storetype PKCS12 -alias paperleaf \
  -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=$name" \
  -storepass:env PL_PASS -keypass:env PL_PASS

esc=${PL_PASS//\\/\\\\}   # Java properties: backslash must be doubled
{
  echo "storeFile=${jks//\\/\\\\}"
  echo "storePassword=$esc"
  echo "keyAlias=paperleaf"
  echo "keyPassword=$esc"
} > "$props"
chmod 600 "$props"

fp=$("$keytool" -list -v -keystore "$jks" -alias paperleaf -storepass:env PL_PASS | grep 'SHA256:' | head -n1 | sed "s/^[[:space:]]*//")
unset PL_PASS PL_PASS2 esc

echo
echo "Key:        $jks"
echo "Properties: $props"
echo "Certificate fingerprint (SHA-256): ${fp#SHA256: }"
echo
echo "BACKUP: copy the .jks file and your password to a safe place off this computer."
echo "If you lose them, installed copies can never be updated. Never share or commit them."
