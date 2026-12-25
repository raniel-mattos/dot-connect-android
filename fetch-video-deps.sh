#!/usr/bin/env bash
# Official binary distributions; no download at session/pairing time.
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p deps
download(){
    local file="$1" url="$2" digest="$3"
    if ! test -f "$file"; then
        curl --fail --silent --show-error --retry 2 --max-time 180 --proto '=https' -o "$file.tmp" "$url"
        echo "$digest  $file.tmp" | sha256sum -c -
        mv "$file.tmp" "$file"
    fi
    echo "$digest  $file" | sha256sum -c -
}
download deps/av-19.1.0-cp312-abi3-manylinux_2_28_x86_64.whl 'https://files.pythonhosted.org/packages/ce/11/93c598ed5b6add25853444c65f0a7a74186d4f919d272ec20f27f28a9af4/av-19.1.0-cp312-abi3-manylinux_2_28_x86_64.whl' 11b038fd6a842030fb7d2bc9bb43c1fe3fe57009f98fe7c9ac9a5c26e1c4c190
if [[ "${1:-}" == "--windows" ]]; then
    download deps/av-19.1.0-cp312-abi3-win_amd64.whl 'https://files.pythonhosted.org/packages/6b/d0/e684dc38aa450adc3734d3fd757d331728a90cb3e14812199ab874b7ed5d/av-19.1.0-cp312-abi3-win_amd64.whl' 08f65c244f6101d295d0562d7fccec842322c6835559054408d5a07a47b85bd7
fi
