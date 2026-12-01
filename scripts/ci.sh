#!/usr/bin/env bash
set -euo pipefail
module="${1:-all}"
case "$module" in all|backend|web|ai|android|docs|images) ;; *) echo 'Unknown module' >&2; exit 2 ;; esac
if [[ "$module" == backend || "$module" == all ]]; then
  (cd backend && bash ./mvnw -B -ntp verify)
fi
if [[ "$module" == web || "$module" == all ]]; then
  node --test scripts/test_*.cjs
fi
if [[ "$module" == ai || "$module" == all ]]; then
  python -m pip install -e 'ai[test]'
  (cd ai && python -m ruff check . && python -m pytest)
fi
if [[ "$module" == android || "$module" == all ]]; then
  (cd android && bash ./gradlew --no-daemon testDebugUnitTest lintDebug assembleDebug)
fi
if [[ "$module" == docs || "$module" == all ]]; then
  python -m pip install -r docs/requirements.txt
  python scripts/build_docs.py --output-dir artifacts/reports
  python scripts/check_pdfs.py --report-dir artifacts/reports
fi
if [[ "$module" == images ]]; then
  : "${BUILD_TAG:?Set an immutable build tag}"
  [[ "$BUILD_TAG" =~ ^[a-zA-Z0-9._-]+$ ]] || exit 2
  docker build -t "classroom-backend:$BUILD_TAG" backend
  docker build -t "classroom-ai:$BUILD_TAG" ai
fi
