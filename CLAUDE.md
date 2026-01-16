# JASM

Bash CLI tool project.

## Project Structure

```
jasm/
├── CLAUDE.md        # Project context for Claude Code
├── jasm             # Main executable script
└── README.md        # Project documentation
```

## Development Guidelines

- Use `#!/usr/bin/env bash` shebang for portability
- Follow Google Shell Style Guide conventions
- Use `set -euo pipefail` for strict error handling
- Quote all variables: `"$var"` not `$var`
- Use `[[ ]]` for conditionals instead of `[ ]`
- Prefer functions over inline code for reusability

## Commands

- Run: `./jasm`
- Make executable: `chmod +x jasm`
- Check syntax: `bash -n jasm`
- Lint: `shellcheck jasm` (if shellcheck is installed)

## Style

- Use lowercase for local variables, UPPERCASE for exported/environment variables
- Use `local` keyword for function-scoped variables
- Add comments for non-obvious logic
