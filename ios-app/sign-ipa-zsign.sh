#!/usr/bin/env bash
set -euo pipefail

# Real iOS/iPadOS .ipa signing via zhlynn/zsign (Linux native or Docker)
# Usage:
#   ./ios-app/sign-ipa-zsign.sh <cert.p12> <p12_password> <profile.mobileprovision> <input.ipa> [output_signed.ipa]

if [ "$#" -lt 4 ]; then
  echo "Usage: $0 <cert.p12> <p12_password> <profile.mobileprovision> <input.ipa> [output_signed.ipa]"
  exit 1
fi

CERT_P12="$1"
P12_PASS="$2"
PROFILE="$3"
INPUT_IPA="$4"
OUTPUT_IPA="${5:-AegisWallet-iOS-Signed.ipa}"

if command -v docker >/dev/null 2>&1; then
  echo "Signing $INPUT_IPA -> $OUTPUT_IPA using Docker (zhlynn/zsign)..."
  docker run --rm -v "$PWD:$PWD" -w "$PWD" zhlynn/zsign \
    -k "$CERT_P12" \
    -p "$P12_PASS" \
    -m "$PROFILE" \
    -o "$OUTPUT_IPA" \
    "$INPUT_IPA"
elif command -v zsign >/dev/null 2>&1; then
  echo "Signing $INPUT_IPA -> $OUTPUT_IPA using local zsign..."
  zsign -k "$CERT_P12" -p "$P12_PASS" -m "$PROFILE" -o "$OUTPUT_IPA" "$INPUT_IPA"
else
  echo "Building zhlynn/zsign from source..."
  sudo apt-get update && sudo apt-get install -y git g++ libssl-dev zip unzip
  TMP_DIR="$(mktemp -d)"
  git clone --depth 1 https://github.com/zhlynn/zsign.git "$TMP_DIR/zsign"
  (cd "$TMP_DIR/zsign" && g++ *.cpp common/*.cpp -lcrypto -O3 -o zsign)
  "$TMP_DIR/zsign/zsign" -k "$CERT_P12" -p "$P12_PASS" -m "$PROFILE" -o "$OUTPUT_IPA" "$INPUT_IPA"
  rm -rf "$TMP_DIR"
fi

echo "Signed IPA ready: $OUTPUT_IPA"
