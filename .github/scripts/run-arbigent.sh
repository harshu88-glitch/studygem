#!/usr/bin/env bash
set -e

APK_PATH="$(ls apk/*.apk | head -n 1)"
echo "Installing $APK_PATH"
adb install -r "$APK_PATH"
adb logcat -c

# Validate YAML loads cleanly before spending AI tokens
arbigent scenarios --project-file=.arbigent/studygem-e2e.yaml

# Build base CLI arguments (keys stay in env vars, never printed)
BASE_ARGS=(
  run
  --os=android
  --ai-type="$AI_TYPE"
  --shard="${SHARD_INDEX}/${SHARD_TOTAL}"
  --project-file=.arbigent/studygem-e2e.yaml
)
if [ "$AI_TYPE" = "gemini" ]; then
  BASE_ARGS+=(--gemini-model-name="$GEMINI_MODEL")
fi
if [ -n "${SCENARIO_TAGS:-}" ]; then
  BASE_ARGS+=(--tags="$SCENARIO_TAGS")
fi
if [ -n "${SUPABASE_URL:-}" ] && [ -n "${SUPABASE_ANON_KEY:-}" ]; then
  BASE_ARGS+=(--variables="supabase_url=$SUPABASE_URL,supabase_anon_key=$SUPABASE_ANON_KEY")
fi

TEST_EXIT=1
if [ "$AI_TYPE" = "gemini" ]; then
  RAW_KEYS="${GEMINI_API_KEYS:-$GEMINI_API_KEY}"
  IFS=',' read -r -a KEY_LIST <<< "$RAW_KEYS"
  COUNT="${#KEY_LIST[@]}"
  if [ "$COUNT" -eq 0 ] || [ -z "${KEY_LIST[0]}" ]; then
    echo "No GEMINI_API_KEYS or GEMINI_API_KEY configured."
    exit 1
  fi
  START_OFFSET=$(( (SHARD_INDEX - 1) % COUNT ))
  echo "Shard ${SHARD_INDEX}/${SHARD_TOTAL}: $COUNT Gemini key(s) loaded for rotation."
  for attempt in $(seq 0 $((COUNT - 1))); do
    IDX=$(( (START_OFFSET + attempt) % COUNT ))
    KEY="$(echo "${KEY_LIST[$IDX]}" | tr -d '[:space:]')"
    [ -z "$KEY" ] && continue
    echo "Attempt $((attempt + 1))/$COUNT using key slot #$((IDX + 1))..."
    set +e
    GEMINI_API_KEY="$KEY" arbigent "${BASE_ARGS[@]}" 2>&1 | tee arbigent_run.log
    RUN_EXIT=${PIPESTATUS[0]}
    set -e
    if [ "$RUN_EXIT" -eq 0 ]; then
      TEST_EXIT=0
      break
    fi
    TEST_EXIT=$RUN_EXIT
    if grep -qiE "429|RESOURCE_EXHAUSTED|quota|rate.?limit|403|PERMISSION_DENIED|are blocked|API_KEY_INVALID|API_KEY_SERVICE_BLOCKED" arbigent_run.log; then
      echo "Key slot #$((IDX + 1)) hit rate/quota limit or was blocked (403) — rotating to next key..."
      continue
    fi
    echo "Non-key failure (exit $RUN_EXIT); stopping rotation."
    break
  done
else
  set +e
  arbigent "${BASE_ARGS[@]}" 2>&1 | tee arbigent_run.log
  TEST_EXIT=${PIPESTATUS[0]}
  set -e
fi

mkdir -p arbigent-debug
adb logcat -d -v time > arbigent-debug/logcat.txt || true
adb exec-out screencap -p > arbigent-debug/final_screen.png || true
exit "$TEST_EXIT"
