#!/usr/bin/env bash
#
# JASM - Joern utilities
# CPG generation and query execution
#

#######################################
# Display Joern installation guide
#######################################
show_joern_installation_guide() {
    cat >&2 <<'EOF'

Joern Installation Guide
========================

Option 1 - Quick Install (Linux/macOS):
  curl -L "https://github.com/joernio/joern/releases/latest/download/joern-install.sh" -o joern-install.sh
  chmod +x joern-install.sh
  sudo ./joern-install.sh
  rm joern-install.sh

Option 2 - Using Coursier (recommended for development):
  # Install coursier first: https://get-coursier.io/
  cs install joern

Option 3 - Docker:
  docker pull ghcr.io/joernio/joern
  # Then use: docker run --rm -v $(pwd):/app ghcr.io/joernio/joern ...

Option 4 - Manual Download:
  Visit https://github.com/joernio/joern/releases
  Download the latest joern-cli package

Requirements:
  - JDK 21 or compatible Java runtime
  - At least 4GB RAM recommended

After installation, ensure 'joern' is in your PATH.
EOF
}

#######################################
# Check if Joern is installed
#######################################
check_joern_installation() {
    log_info "Checking Joern installation..."

    if ! command_exists joern; then
        log_error "Joern is not installed or not in PATH"
        show_joern_installation_guide
        exit 2
    fi

    log_info "Found Joern in PATH"

    # Check for joern-parse (used for CPG generation)
    if command_exists joern-parse; then
        log_debug "Found joern-parse"
    else
        log_debug "joern-parse not found, will use joern directly"
    fi
}

#######################################
# Get language identifier for Joern
# Arguments:
#   $1 - Framework name
# Outputs:
#   Language identifier
#######################################
get_joern_language() {
    local framework="$1"

    case "$framework" in
        spring)
            echo "javasrc"
            ;;
        django)
            echo "pythonsrc"
            ;;
        express)
            echo "jssrc"
            ;;
        *)
            die "Unknown framework: $framework" 1
            ;;
    esac
}

#######################################
# Generate Code Property Graph
# Arguments:
#   $1 - Target directory
#   $2 - Framework type
#######################################
generate_cpg() {
    local target_dir="$1"
    local framework="$2"
    local language

    language=$(get_joern_language "$framework")

    log_info "Generating CPG for ${framework} (${language})..."
    log_debug "Target directory: ${target_dir}"

    CPG_FILE="${TMP_DIR}/cpg.bin"

    # Try joern-parse first (preferred method)
    if command_exists joern-parse; then
        log_debug "Using joern-parse for CPG generation"

        if ! joern-parse "${target_dir}" \
            --language "${language}" \
            --output "${CPG_FILE}" 2>"${TMP_DIR}/cpg_errors.log"; then

            log_error "CPG generation failed"
            log_debug "Error output: $(cat "${TMP_DIR}/cpg_errors.log")"
            show_cpg_troubleshooting
            exit 4
        fi
    else
        # Fallback: use joern with importCode
        log_debug "Using joern with importCode for CPG generation"

        local import_script="${TMP_DIR}/import_cpg.sc"
        cat > "${import_script}" <<EOF
@main def exec() = {
  importCode("${target_dir}", language="${language}")
  save("${CPG_FILE}")
}
EOF

        if ! joern --script "${import_script}" 2>"${TMP_DIR}/cpg_errors.log"; then
            log_error "CPG generation failed"
            log_debug "Error output: $(cat "${TMP_DIR}/cpg_errors.log")"
            show_cpg_troubleshooting
            exit 4
        fi
    fi

    if [[ ! -f "${CPG_FILE}" ]]; then
        die "CPG file was not created" 4
    fi

    local cpg_size
    cpg_size=$(du -h "${CPG_FILE}" | cut -f1)
    log_info "CPG generated successfully (${cpg_size})"
}

#######################################
# Display CPG troubleshooting tips
#######################################
show_cpg_troubleshooting() {
    cat >&2 <<'EOF'

CPG Generation Troubleshooting
==============================

Common issues:
1. Syntax errors in source code - ensure code compiles
2. Unsupported language version
3. Insufficient memory - try: export _JAVA_OPTIONS='-Xmx4g'
4. Missing dependencies in classpath

For verbose output, run with -v flag.
EOF
}

#######################################
# Run framework-specific Joern queries
# Arguments:
#   $1 - Framework type
#######################################
run_framework_queries() {
    local framework="$1"
    local query_script="${SCRIPT_DIR}/lib/queries/${framework}.sc"

    if [[ ! -f "${query_script}" ]]; then
        die "Query script not found: ${query_script}" 5
    fi

    QUERY_OUTPUT="${TMP_DIR}/query_results.json"

    log_info "Running ${framework} endpoint queries..."
    log_debug "Query script: ${query_script}"
    log_debug "CPG file: ${CPG_FILE}"

    # Execute Joern query
    if ! joern --script "${query_script}" \
        --param "cpgFile=${CPG_FILE}" \
        --param "outFile=${QUERY_OUTPUT}" 2>"${TMP_DIR}/query_errors.log"; then

        log_error "Query execution failed"
        if [[ -f "${TMP_DIR}/query_errors.log" ]]; then
            log_debug "Error output: $(cat "${TMP_DIR}/query_errors.log")"
        fi

        # Check if we got partial results
        if [[ -f "${QUERY_OUTPUT}" ]] && [[ -s "${QUERY_OUTPUT}" ]]; then
            log_warn "Partial results available, proceeding..."
        else
            exit 5
        fi
    fi

    if [[ ! -f "${QUERY_OUTPUT}" ]]; then
        die "Query produced no output" 5
    fi

    # Validate JSON output
    if command_exists jq; then
        if ! jq empty "${QUERY_OUTPUT}" 2>/dev/null; then
            log_warn "Query output may not be valid JSON"
        fi
    fi

    local endpoint_count
    if command_exists jq; then
        endpoint_count=$(jq 'length' "${QUERY_OUTPUT}" 2>/dev/null || echo "unknown")
    else
        endpoint_count="unknown"
    fi
    log_info "Found ${endpoint_count} endpoints"
}
