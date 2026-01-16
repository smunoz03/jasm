#!/usr/bin/env bash
#
# JASM - Common utilities
# Logging, error handling, and shared functions
#

#######################################
# Logging functions
#######################################

log_info() {
    echo "[INFO] $*" >&2
}

log_warn() {
    echo "[WARN] $*" >&2
}

log_error() {
    echo "[ERROR] $*" >&2
}

log_debug() {
    if [[ "${VERBOSE:-false}" == "true" ]]; then
        echo "[DEBUG] $*" >&2
    fi
}

#######################################
# Exit with error message
# Arguments:
#   $1 - Error message
#   $2 - Exit code (default: 1)
#######################################
die() {
    log_error "$1"
    exit "${2:-1}"
}

#######################################
# Cleanup handler for EXIT trap
#######################################
cleanup() {
    local exit_code=$?
    if [[ -d "${TMP_DIR:-}" ]]; then
        log_debug "Cleaning up temp directory: ${TMP_DIR}"
        rm -rf "${TMP_DIR}"
    fi
    exit "${exit_code}"
}

#######################################
# Escape string for JSON output
# Arguments:
#   $1 - String to escape
# Outputs:
#   Escaped string
#######################################
json_escape() {
    local input="$1"
    # Escape backslashes, quotes, and control characters
    printf '%s' "$input" | sed 's/\\/\\\\/g; s/"/\\"/g; s/\t/\\t/g' | tr -d '\n'
}

#######################################
# Check if command exists
# Arguments:
#   $1 - Command name
# Returns:
#   0 if exists, 1 otherwise
#######################################
command_exists() {
    command -v "$1" &>/dev/null
}

#######################################
# Get current timestamp in ISO 8601 format
# Outputs:
#   Timestamp string
#######################################
get_timestamp() {
    date -u +"%Y-%m-%dT%H:%M:%SZ"
}
