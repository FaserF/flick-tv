#!/usr/bin/env sh
# Generate synthetic E2E test media (movie, episode, music, EN+CJK subtitles) via ffmpeg.
set -eu

OUT="${1:-/media}"
apk add --no-cache ffmpeg >/dev/null 2>&1 || true

mkdir -p \
  "${OUT}/movies/Sample Movie (2026)" \
  "${OUT}/shows/Sample Series/Season 01" \
  "${OUT}/music/Test Artist/Test Album"

if [ ! -f "${OUT}/movies/Sample Movie (2026)/Sample Movie (2026).mp4" ]; then
  ffmpeg -y -f lavfi -i testsrc=duration=2:size=640x360:rate=24 \
    -f lavfi -i sine=frequency=440:duration=2 \
    -c:v libx264 -pix_fmt yuv420p -c:a aac -shortest \
    "${OUT}/movies/Sample Movie (2026)/Sample Movie (2026).mp4" >/dev/null 2>&1
fi

cat > "${OUT}/movies/Sample Movie (2026)/Sample Movie (2026).en.srt" <<'EOF'
1
00:00:00,100 --> 00:00:01,900
Hello SmartHome Launcher E2E
EOF

cat > "${OUT}/movies/Sample Movie (2026)/Sample Movie (2026).zh.srt" <<'EOF'
1
00:00:00,100 --> 00:00:01,900
你好，智能家居启动器测试字幕
EOF

if [ ! -f "${OUT}/shows/Sample Series/Season 01/Sample Series S01E01.mp4" ]; then
  cp "${OUT}/movies/Sample Movie (2026)/Sample Movie (2026).mp4" \
     "${OUT}/shows/Sample Series/Season 01/Sample Series S01E01.mp4"
fi

if [ ! -f "${OUT}/music/Test Artist/Test Album/01 - Test Track.flac" ]; then
  ffmpeg -y -f lavfi -i sine=frequency=523.25:duration=2 \
    -metadata title="Test Track" -metadata artist="Test Artist" -metadata album="Test Album" \
    "${OUT}/music/Test Artist/Test Album/01 - Test Track.flac" >/dev/null 2>&1
fi

echo "E2E media seeded under ${OUT}"
