#!/bin/bash
# bin/docker-build.sh - Build Docker image for FileServ

set -e

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

# Source common functions
# shellcheck source=common.sh
source "$SCRIPT_DIR/common.sh"

# Default values
IMAGE_NAME="fileserv-app"
QUIET=${QUIET:-false}
VERBOSE=${VERBOSE:-false}

show_help() {
  echo "Usage: $0 [OPTIONS]"
  echo ""
  echo "Builds the Docker image for FileServ if necessary."
  echo ""
  echo "Options:"
  echo "  --help         Show this help message"
  echo "  -q, --quiet    Minimize output"
  echo "  -v, --verbose  Show detailed output"
  echo "  --force        Force rebuild even if up to date"
}

FORCE=false

while [[ $# -gt 0 ]]; do
  case $1 in
  --help)
    show_help
    exit 0
    ;;
  -q|--quiet)
    QUIET=true
    shift
    ;;
  -v|--verbose)
    VERBOSE=true
    shift
    ;;
  --force)
    FORCE=true
    shift
    ;;
  *)
    show_help
    error "Unknown parameter: $1"
    ;;
  esac
done

export QUIET
export VERBOSE

log "=== Building Docker Image ==="

if ! command -v docker >/dev/null 2>&1; then
  warn "docker command not found. Skipping Docker build."
  exit 0
fi

rebuild=false
reason=""

if [ "$FORCE" = true ]; then
  rebuild=true
  reason="forced"
elif ! docker image inspect "$IMAGE_NAME" >/dev/null 2>&1; then
  rebuild=true
  reason="image missing"
else
  # Simple change detection: check if Dockerfile or target JAR is newer than the image
  IMAGE_TIME=$(docker image inspect "$IMAGE_NAME" --format '{{.Created}}')
  
  if [[ "$OSTYPE" == "darwin"* ]]; then
    # macOS date handling
    IMAGE_TS=$(date -j -f "%Y-%m-%dT%H:%M:%S" "${IMAGE_TIME:0:19}" "+%s" 2>/dev/null || date -j -f "%Y-%m-%dT%H:%M:%S%z" "${IMAGE_TIME}" "+%s" 2>/dev/null || echo 0)
  else
    # Linux date handling
    IMAGE_TS=$(date -d "$IMAGE_TIME" "+%s" 2>/dev/null || echo 0)
  fi

  # Check a few key files
  # find -newermt is available in most modern find versions (GNU find)
  # On macOS, it's also available in modern versions.
  NEWER_FILE=$(find Dockerfile docker-entrypoint.sh fileserv-app/target/fileserv-app.jar -newermt "@$IMAGE_TS" 2>/dev/null | head -n 1)
  
  if [ -n "$NEWER_FILE" ]; then
    rebuild=true
    reason="files changed ($NEWER_FILE)"
  fi
fi

if [ "$rebuild" = true ]; then
  log "Building Docker image $IMAGE_NAME ($reason)..."
  DOCKER_BUILD_OPTS=""
  if [ "$QUIET" = true ]; then
    DOCKER_BUILD_OPTS="$DOCKER_BUILD_OPTS --quiet"
  fi
  # shellcheck disable=SC2086
  docker build $DOCKER_BUILD_OPTS -t "$IMAGE_NAME" "$SCRIPT_DIR/.." || error "Error building docker image"
else
  log "Docker image $IMAGE_NAME is up to date. Skipping."
fi
