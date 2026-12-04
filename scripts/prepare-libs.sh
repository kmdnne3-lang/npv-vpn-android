#!/usr/bin/env bash
# Fetches the two public pieces the lite app needs (same sources CI used before):
#   1. libv2ray.aar (Xray core, gomobile) - 2dust/AndroidLibXrayLite v26.11.26
#   2. geoip.dat / geosite.dat            - v2fly geo releases
# Safe to run repeatedly (skips when the file is already present).
set -e
cd "$(dirname "$0")/.."

LIBV2RAY_URL="https://github.com/2dust/AndroidLibXrayLite/releases/download/v26.11.26/libv2ray.aar"
GEOIP_URL="https://github.com/v2fly/geoip/releases/latest/download/geoip.dat"
GEOSITE_URL="https://github.com/Loyalsoldier/v2ray-rules-dat/releases/latest/download/geosite.dat"

mkdir -p app/libs app/src/main/assets

if [ ! -f app/libs/libv2ray.aar ]; then
    echo "fetching libv2ray.aar ..."
    curl -sSL --retry 3 -o app/libs/libv2ray.aar "$LIBV2RAY_URL"
fi

if [ ! -f app/src/main/assets/geoip.dat ]; then
    echo "fetching geoip.dat ..."
    curl -sSL --retry 3 -o app/src/main/assets/geoip.dat "$GEOIP_URL"
fi

if [ ! -f app/src/main/assets/geosite.dat ]; then
    echo "fetching geosite.dat ..."
    curl -sSL --retry 3 -o app/src/main/assets/geosite.dat "$GEOSITE_URL"
fi

ls -la app/libs app/src/main/assets
echo "libs ready"
