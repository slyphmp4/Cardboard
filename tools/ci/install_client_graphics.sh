#!/usr/bin/env bash
# Ubuntu 24.04 GitHub runners. Limit only the download, never interrupt dpkg.
set -euo pipefail

packages=(xvfb libgl1-mesa-dri mesa-vulkan-drivers libvulkan1 libflite1 xcursor-themes)
options=()
sudo apt-get update
if sudo timeout 120s apt-get --download-only -y install "${packages[@]}"; then
    echo 'Client graphics packages downloaded'
else
    status=$?
    # A slow mirror exhausted the job before the client ran. Keep package,
    # signature and dependency errors fatal. Retry only an actual timeout.
    if [[ $status != 124 ]]; then exit "$status"; fi
    echo '::warning::Runner mirror timed out, retrying via the signed Ubuntu archive'
    sources=$(mktemp --suffix=.list)
    trap 'rm -f -- "$sources"' EXIT
    cat > "$sources" <<'SOURCES'
deb [signed-by=/usr/share/keyrings/ubuntu-archive-keyring.gpg] https://archive.ubuntu.com/ubuntu noble main universe restricted multiverse
deb [signed-by=/usr/share/keyrings/ubuntu-archive-keyring.gpg] https://archive.ubuntu.com/ubuntu noble-updates main universe restricted multiverse
deb [signed-by=/usr/share/keyrings/ubuntu-archive-keyring.gpg] https://security.ubuntu.com/ubuntu noble-security main universe restricted multiverse
SOURCES
    options=(-o "Dir::Etc::sourcelist=$sources" -o Dir::Etc::sourceparts=-
             -o APT::Get::List-Cleanup=false -o Acquire::Languages=none)
    sudo timeout 120s apt-get "${options[@]}" update --error-on=any
    sudo timeout 180s apt-get "${options[@]}" --download-only -y install "${packages[@]}"
fi
sudo apt-get "${options[@]}" --no-download -y install "${packages[@]}"
for package in "${packages[@]}"; do
    [[ $(dpkg-query -W -f='${db:Status-Status}' "$package") == installed ]]
done
