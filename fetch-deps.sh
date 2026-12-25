#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p deps
download(){
    local file="$1" url="$2" digest="$3"
    if ! test -f "$file"; then
        curl --fail --silent --show-error --retry 2 --max-time 90 --proto '=https' -o "$file.tmp" "$url"
        echo "$digest  $file.tmp" | sha256sum -c -
        mv "$file.tmp" "$file"
    fi
    echo "$digest  $file" | sha256sum -c -
}
download deps/zxing-core-3.5.3.jar 'https://repo.maven.apache.org/maven2/com/google/zxing/core/3.5.3/core-3.5.3.jar' 8d8064c1636fdaef7189dd9055c7d59950a8940a12f2293956446ec3c109fd82
download deps/qrcode-8.2-py3-none-any.whl 'https://files.pythonhosted.org/packages/dd/b8/d2d6d731733f51684bbf76bf34dab3b70a9148e8f2cef2bb544fccec681a/qrcode-8.2-py3-none-any.whl' 16e64e0716c14960108e85d853062c9e8bba5ca8252c0b4d0231b9df4060ff4f
