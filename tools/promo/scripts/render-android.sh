#!/bin/zsh
# Renders the Android promo into docs/assets/: four MP4s (16:9 and 9:16, English and Traditional Chinese),
# a GIF preview cut from the 16:9 English video, and the phone app screenshots.
#
#   tools/promo/scripts/render-android.sh [capture dir | --none] [--test]
#
# capture dir: output of capture/android-capture.sh (default: the newest one); --none renders with the
# mock-ups (placeholders are labelled on screen; never commit those videos). --test renders 2 s of each
# composition into out/ only. MAX_BYTES (default 4 MiB) caps each MP4 and the GIF: an MP4 over it is
# re-encoded two-pass at the bitrate that fits; the GIF drops width, then frame rate, until it fits.
setopt pipefail no_nomatch
cd ${0:A:h}/..
PROMO=$PWD
ASSETS=${ASSETS:-$PROMO/../../docs/assets}
MAX=${MAX_BYTES:-4194304}
CRF=${CRF:-23}
FFMPEG=${FFMPEG:-$(command -v ffmpeg || print /opt/homebrew/bin/ffmpeg)}
FFPROBE=${FFPROBE:-$(command -v ffprobe || print /opt/homebrew/bin/ffprobe)}
NODE=${NODE:-$(command -v node || print $HOME/.local/bin/node)}
REMOTION=($NODE $PROMO/node_modules/@remotion/cli/remotion-cli.js)
# The GIF shows the watch → tablet beat: it starts at frame 93 (title 105 frames minus the 12-frame fade)
# and runs long enough to reach the Dark theme switch turning the tablet dark.
GIF_START=${GIF_START:-3.4}; GIF_SECONDS=${GIF_SECONDS:-10}

CAPTURE=; TEST=0
for a in "$@"; do
  case $a in
    --test) TEST=1 ;;
    *) CAPTURE=$a ;;
  esac
done

log() { print -r -- "[render-android] $*"; }
bytes() { stat -f %z "$1" 2>/dev/null || stat -c %s "$1"; }

$NODE scripts/sync-android-assets.mjs $CAPTURE || exit 1
mkdir -p out

typeset -a JOBS
JOBS=(Android-en android-demo-16x9-en.mp4 Android-zh android-demo-16x9-zh.mp4
      AndroidVertical-en android-demo-9x16-en.mp4 AndroidVertical-zh android-demo-9x16-zh.mp4)

if [[ $TEST == 1 ]]; then
  for id file in $JOBS; do
    SECONDS=0
    $REMOTION render src/index.ts $id out/test-$file --codec=h264 --crf=$CRF --frames=150-209 --log=error || exit 1
    log "test $id: out/test-$file $(bytes out/test-$file) bytes in ${SECONDS}s"
  done
  exit 0
fi

fit() {  # file: re-encode two-pass when it is over MAX
  local f=$1 size dur kbps
  size=$(bytes $f)
  (( size <= MAX )) && { log "$f: $size bytes"; return 0; }
  dur=$($FFPROBE -v error -show_entries format=duration -of csv=p=0 $f)
  kbps=$(printf '%.0f' $(( MAX * 8.0 * 0.92 / dur / 1000.0 )))
  log "$f: $size bytes > $MAX, two-pass at ${kbps} kbit/s"
  ( cd out && $FFMPEG -y -loglevel error -i ${f:t} -c:v libx264 -b:v ${kbps}k -pass 1 -an -f mp4 /dev/null &&
    $FFMPEG -y -loglevel error -i ${f:t} -c:v libx264 -b:v ${kbps}k -pass 2 -an -pix_fmt yuv420p -movflags +faststart fit-${f:t} &&
    mv fit-${f:t} ${f:t}; rm -f ffmpeg2pass-0.log ffmpeg2pass-0.log.mbtree ) || return 1
  log "$f: $(bytes $f) bytes after re-encode"
}

for id file in $JOBS; do
  SECONDS=0
  $REMOTION render src/index.ts $id out/$file --codec=h264 --crf=$CRF --log=error || exit 1
  log "$id rendered in ${SECONDS}s"
  fit out/$file || exit 1
  cp out/$file $ASSETS/$file
done

# GIF preview: palette per clip, then shrink until it fits.
gif=$ASSETS/android-demo-preview.gif
for width fps in 860 12 760 12 680 12 680 10 600 10 520 10; do
  $FFMPEG -y -loglevel error -ss $GIF_START -t $GIF_SECONDS -i out/android-demo-16x9-en.mp4 \
    -vf "fps=$fps,scale=$width:-1:flags=lanczos,split[a][b];[a]palettegen=max_colors=160:stats_mode=diff[p];[b][p]paletteuse=dither=bayer:bayer_scale=4:diff_mode=rectangle" \
    -loop 0 $gif || exit 1
  log "GIF ${width}px ${fps} fps: $(bytes $gif) bytes"
  (( $(bytes $gif) <= MAX )) && break
done
(( $(bytes $gif) <= MAX )) || { log "GIF still over $MAX bytes"; exit 1; }

# Screenshots for the README, scaled down (the raw captures stay in the capture folder).
mkdir -p $ASSETS/android
for f in public/android/*.png(N); do
  $FFMPEG -y -loglevel error -i $f -vf "scale='min(1280,iw)':-2:flags=lanczos" $ASSETS/android/${f:t}
  log "screenshot ${f:t}: $(bytes $ASSETS/android/${f:t}) bytes"
done
log "done"
