#!/usr/bin/env bash
#
# JASM - JSON output builder
# Assembles final JSON output with metadata and summary
#

#######################################
# Build final JSON output
# Arguments:
#   $1 - Output file path
#######################################
build_json_output() {
    local output_file="$1"
    local timestamp
    local endpoint_count
    local method_counts

    timestamp=$(get_timestamp)

    log_info "Building JSON output..."

    # Read raw endpoints from query output
    if [[ ! -f "${QUERY_OUTPUT}" ]]; then
        die "No query output to process" 5
    fi

    # Calculate summary statistics
    if command_exists jq; then
        endpoint_count=$(jq 'length' "${QUERY_OUTPUT}" 2>/dev/null || echo "0")
        method_counts=$(jq -r '
          group_by(.method) |
          map({key: .[0].method, value: length}) |
          from_entries
        ' "${QUERY_OUTPUT}" 2>/dev/null || echo "{}")
    else
        endpoint_count=$(grep -c '"path"' "${QUERY_OUTPUT}" 2>/dev/null || echo "0")
        method_counts="{}"
    fi

    log_debug "Endpoint count: ${endpoint_count}"

    # Build final JSON with metadata
    if command_exists jq; then
        build_json_with_jq "${output_file}" "${timestamp}" "${endpoint_count}" "${method_counts}"
    else
        build_json_manually "${output_file}" "${timestamp}" "${endpoint_count}"
    fi

    log_debug "Output written to: ${output_file}"
}

#######################################
# Build JSON using jq (preferred)
#######################################
build_json_with_jq() {
    local output_file="$1"
    local timestamp="$2"
    local endpoint_count="$3"
    local method_counts="$4"

    jq -n \
        --arg tool "jasm" \
        --arg version "${VERSION}" \
        --arg timestamp "${timestamp}" \
        --arg target "${TARGET_DIR}" \
        --arg framework "${DETECTED_FRAMEWORK}" \
        --argjson total "${endpoint_count}" \
        --argjson byMethod "${method_counts}" \
        --slurpfile endpoints "${QUERY_OUTPUT}" \
        '{
            metadata: {
                tool: $tool,
                version: $version,
                timestamp: $timestamp,
                target: $target,
                framework: $framework,
                summary: {
                    totalEndpoints: $total,
                    byMethod: $byMethod
                }
            },
            endpoints: $endpoints[0]
        }' > "${output_file}"
}

#######################################
# Build JSON manually (fallback without jq)
#######################################
build_json_manually() {
    local output_file="$1"
    local timestamp="$2"
    local endpoint_count="$3"
    local endpoints_json

    # Read the raw endpoints JSON
    endpoints_json=$(cat "${QUERY_OUTPUT}")

    # Escape special characters in target path
    local escaped_target
    escaped_target=$(json_escape "${TARGET_DIR}")

    cat > "${output_file}" <<EOF
{
  "metadata": {
    "tool": "jasm",
    "version": "${VERSION}",
    "timestamp": "${timestamp}",
    "target": "${escaped_target}",
    "framework": "${DETECTED_FRAMEWORK}",
    "summary": {
      "totalEndpoints": ${endpoint_count},
      "byMethod": {}
    }
  },
  "endpoints": ${endpoints_json}
}
EOF
}

#######################################
# Pretty print JSON file (if jq available)
# Arguments:
#   $1 - File path
#######################################
pretty_print_json() {
    local file="$1"

    if command_exists jq; then
        local tmp_file
        tmp_file=$(mktemp)
        if jq '.' "${file}" > "${tmp_file}" 2>/dev/null; then
            mv "${tmp_file}" "${file}"
        else
            rm -f "${tmp_file}"
        fi
    fi
}
