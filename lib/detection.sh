#!/usr/bin/env bash
#
# JASM - Framework detection
# Auto-detect web framework based on project files
#

#######################################
# Detect Spring/Java framework
# Arguments:
#   $1 - Target directory
# Returns:
#   0 if Spring detected, 1 otherwise
#######################################
detect_spring() {
    local dir="$1"

    # Check pom.xml for Spring dependencies
    if [[ -f "${dir}/pom.xml" ]]; then
        if grep -qi "spring" "${dir}/pom.xml" 2>/dev/null; then
            log_debug "Found Spring in pom.xml"
            return 0
        fi
    fi

    # Check build.gradle for Spring dependencies
    if [[ -f "${dir}/build.gradle" ]]; then
        if grep -qi "spring" "${dir}/build.gradle" 2>/dev/null; then
            log_debug "Found Spring in build.gradle"
            return 0
        fi
    fi

    # Check build.gradle.kts for Spring dependencies
    if [[ -f "${dir}/build.gradle.kts" ]]; then
        if grep -qi "spring" "${dir}/build.gradle.kts" 2>/dev/null; then
            log_debug "Found Spring in build.gradle.kts"
            return 0
        fi
    fi

    return 1
}

#######################################
# Detect Django/Python framework
# Arguments:
#   $1 - Target directory
# Returns:
#   0 if Django detected, 1 otherwise
#######################################
detect_django() {
    local dir="$1"

    # Check for manage.py (Django project indicator)
    if [[ -f "${dir}/manage.py" ]]; then
        if grep -q "django" "${dir}/manage.py" 2>/dev/null; then
            log_debug "Found Django manage.py"
            return 0
        fi
    fi

    # Check requirements.txt for Django
    if [[ -f "${dir}/requirements.txt" ]]; then
        if grep -qi "^django" "${dir}/requirements.txt" 2>/dev/null; then
            log_debug "Found Django in requirements.txt"
            return 0
        fi
    fi

    # Check pyproject.toml for Django
    if [[ -f "${dir}/pyproject.toml" ]]; then
        if grep -qi "django" "${dir}/pyproject.toml" 2>/dev/null; then
            log_debug "Found Django in pyproject.toml"
            return 0
        fi
    fi

    # Check for urls.py files (Django URL patterns)
    if find "$dir" -maxdepth 3 -name "urls.py" -type f 2>/dev/null | head -1 | grep -q .; then
        log_debug "Found urls.py file"
        return 0
    fi

    return 1
}

#######################################
# Detect Express/Node.js framework
# Arguments:
#   $1 - Target directory
# Returns:
#   0 if Express detected, 1 otherwise
#######################################
detect_express() {
    local dir="$1"

    # Check package.json for Express dependency
    if [[ -f "${dir}/package.json" ]]; then
        if grep -q '"express"' "${dir}/package.json" 2>/dev/null; then
            log_debug "Found Express in package.json"
            return 0
        fi
        # Also check for common Express-like frameworks
        if grep -qE '"(fastify|koa|hapi)"' "${dir}/package.json" 2>/dev/null; then
            log_debug "Found Express-compatible framework in package.json"
            return 0
        fi
    fi

    return 1
}

#######################################
# Auto-detect framework based on project files
# Arguments:
#   $1 - Target directory path
# Sets:
#   DETECTED_FRAMEWORK global variable
#######################################
detect_framework() {
    local target_dir="$1"

    log_info "Detecting framework..."

    # Priority-ordered detection
    if detect_spring "$target_dir"; then
        DETECTED_FRAMEWORK="spring"
    elif detect_django "$target_dir"; then
        DETECTED_FRAMEWORK="django"
    elif detect_express "$target_dir"; then
        DETECTED_FRAMEWORK="express"
    else
        die "Unable to detect supported framework in ${target_dir}. Use -f to specify framework manually." 3
    fi

    log_info "Detected framework: ${DETECTED_FRAMEWORK}"
}
