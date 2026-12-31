#!/usr/bin/env bash
set -euo pipefail

# Generate a release signing keystore for Castflow outside the git repository
# and print safe instructions for GitHub Actions secrets and local builds.

REPO_SLUG="stdinin/Castflow"
DEFAULT_KEYSTORE="${HOME}/.config/castflow/castflow-release.jks"
KEYSTORE_PATH="$DEFAULT_KEYSTORE"
KEY_ALIAS="${CASTFLOW_KEY_ALIAS:-castflow}"
DNAME="CN=Castflow Release, OU=Android, O=Castflow, L=Unknown, ST=Unknown, C=US"
VALIDITY_DAYS="10000"
BASE64_OUT=""
WRITE_LOCAL_PROPERTIES=0
FORCE=0
NON_INTERACTIVE=0

usage() {
    cat <<EOF
Usage: $(basename "$0") [options]

Generates a 4096-bit RSA PKCS12 release signing keystore outside the git
repository and prints GitHub Actions secret and local Gradle setup instructions.

Options:
  --keystore <path>         Output keystore path (default: $DEFAULT_KEYSTORE)
  --alias <name>            Key alias (default: castflow or \$CASTFLOW_KEY_ALIAS)
  --dname <dn>              Certificate distinguished name
  --validity <days>         Certificate validity in days (default: 10000)
  --base64-out <path>       Write single-line base64 keystore to file (chmod 600);
                            never prints base64 secrets to stdout
  --write-local-properties  Write untracked android-client/keystore.properties (chmod 600)
  --non-interactive         Read passwords from CASTFLOW_KEYSTORE_PASSWORD and
                            CASTFLOW_KEY_PASSWORD env vars instead of prompting
  --force                   Overwrite an existing keystore (CAUTION: breaks upgrades
                            for existing users if you replace an active release key)
  -h, --help                Show this help message
EOF
}

while [[ $# -gt 0 ]]; do
    case "$1" in
        --keystore)
            KEYSTORE_PATH="${2:?--keystore requires a path}"
            shift 2
            ;;
        --alias)
            KEY_ALIAS="${2:?--alias requires a value}"
            shift 2
            ;;
        --dname)
            DNAME="${2:?--dname requires a value}"
            shift 2
            ;;
        --validity)
            VALIDITY_DAYS="${2:?--validity requires a number of days}"
            shift 2
            ;;
        --base64-out)
            BASE64_OUT="${2:?--base64-out requires a file path}"
            shift 2
            ;;
        --write-local-properties)
            WRITE_LOCAL_PROPERTIES=1
            shift
            ;;
        --non-interactive)
            NON_INTERACTIVE=1
            shift
            ;;
        --force)
            FORCE=1
            shift
            ;;
        -h|--help)
            usage
            exit 0
            ;;
        *)
            echo "Unknown option: $1" >&2
            usage >&2
            exit 2
            ;;
    esac
done

if ! command -v keytool >/dev/null 2>&1; then
    echo "Error: 'keytool' not found on PATH. Install JDK 17+ first." >&2
    exit 1
fi

if [[ ! "$VALIDITY_DAYS" =~ ^[0-9]+$ ]] || [[ "$VALIDITY_DAYS" -le 0 ]]; then
    echo "Error: --validity must be a positive integer." >&2
    exit 1
fi

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(git -C "$SCRIPT_DIR" rev-parse --show-toplevel 2>/dev/null || (cd "$SCRIPT_DIR/.." && pwd))"

resolve_path() {
    local input="$1"
    if [[ "$input" == "~/"* ]]; then
        input="${HOME}/${input#~/}"
    fi
    local dir base
    dir="$(dirname "$input")"
    base="$(basename "$input")"
    mkdir -p "$dir"
    printf '%s/%s\n' "$(cd "$dir" && pwd -P)" "$base"
}

assert_outside_repo() {
    local target="$1"
    local label="$2"
    local repo_real
    repo_real="$(cd "$REPO_ROOT" && pwd -P)"
    case "$target" in
        "$repo_real"|"$repo_real"/*)
            echo "Error: $label must be stored outside the git repository ($repo_real)." >&2
            echo "Refusing to write to: $target" >&2
            exit 1
            ;;
    esac
}

umask 077

KEYSTORE_PATH="$(resolve_path "$KEYSTORE_PATH")"
assert_outside_repo "$KEYSTORE_PATH" "Keystore file"

if [[ -n "$BASE64_OUT" ]]; then
    BASE64_OUT="$(resolve_path "$BASE64_OUT")"
    assert_outside_repo "$BASE64_OUT" "Base64 output file"
fi

if [[ -e "$KEYSTORE_PATH" ]]; then
    if [[ "$FORCE" -ne 1 ]]; then
        echo "Error: Keystore already exists at: $KEYSTORE_PATH" >&2
        echo "Refusing to overwrite without --force (replacing an active release key breaks in-place APK upgrades)." >&2
        exit 1
    fi
    rm -f "$KEYSTORE_PATH"
fi

prompt_secret() {
    local prompt_text="$1"
    local var_name="$2"
    local first="" second=""
    while true; do
        read -r -s -p "$prompt_text: " first
        echo >&2
        if [[ ${#first} -lt 6 ]]; then
            echo "Password must be at least 6 characters." >&2
            continue
        fi
        read -r -s -p "Confirm $prompt_text: " second
        echo >&2
        if [[ "$first" != "$second" ]]; then
            echo "Passwords did not match. Please try again." >&2
            continue
        fi
        printf -v "$var_name" '%s' "$first"
        break
    done
}

STORE_PASS="${CASTFLOW_KEYSTORE_PASSWORD:-}"
KEY_PASS="${CASTFLOW_KEY_PASSWORD:-}"

if [[ "$NON_INTERACTIVE" -eq 1 ]]; then
    if [[ -z "$STORE_PASS" ]]; then
        echo "Error: CASTFLOW_KEYSTORE_PASSWORD must be set in --non-interactive mode." >&2
        exit 1
    fi
    if [[ ${#STORE_PASS} -lt 6 ]]; then
        echo "Error: CASTFLOW_KEYSTORE_PASSWORD must be at least 6 characters." >&2
        exit 1
    fi
    if [[ -z "$KEY_PASS" ]]; then
        KEY_PASS="$STORE_PASS"
    fi
else
    if [[ -z "$STORE_PASS" ]]; then
        prompt_secret "Keystore password (used for PKCS12 store and key)" STORE_PASS
    elif [[ ${#STORE_PASS} -lt 6 ]]; then
        echo "Error: CASTFLOW_KEYSTORE_PASSWORD must be at least 6 characters." >&2
        exit 1
    fi
    if [[ -z "$KEY_PASS" ]]; then
        # PKCS12 uses a single password for both keystore and key entry.
        KEY_PASS="$STORE_PASS"
    fi
fi

export CASTFLOW_KEYSTORE_PASSWORD="$STORE_PASS"
export CASTFLOW_KEY_PASSWORD="$KEY_PASS"

keytool -genkeypair \
    -v \
    -keystore "$KEYSTORE_PATH" \
    -storetype PKCS12 \
    -alias "$KEY_ALIAS" \
    -keyalg RSA \
    -keysize 4096 \
    -validity "$VALIDITY_DAYS" \
    -dname "$DNAME" \
    -storepass:env CASTFLOW_KEYSTORE_PASSWORD \
    -keypass:env CASTFLOW_KEY_PASSWORD >/dev/null

chmod 600 "$KEYSTORE_PATH"

if [[ -n "$BASE64_OUT" ]]; then
    base64 < "$KEYSTORE_PATH" | tr -d '\n' > "$BASE64_OUT"
    chmod 600 "$BASE64_OUT"
fi

if [[ "$WRITE_LOCAL_PROPERTIES" -eq 1 ]]; then
    LOCAL_PROPS_PATH="${REPO_ROOT}/android-client/keystore.properties"
    escape_prop() {
        printf '%s' "$1" | sed 's/\\/\\\\/g'
    }
    cat > "$LOCAL_PROPS_PATH" <<EOF
storeFile=$(escape_prop "$KEYSTORE_PATH")
storePassword=$(escape_prop "$STORE_PASS")
keyAlias=$(escape_prop "$KEY_ALIAS")
keyPassword=$(escape_prop "$KEY_PASS")
EOF
    chmod 600 "$LOCAL_PROPS_PATH"
fi

FINGERPRINT="$(keytool -list -keystore "$KEYSTORE_PATH" -alias "$KEY_ALIAS" -storepass:env CASTFLOW_KEYSTORE_PASSWORD 2>/dev/null | grep -i 'SHA-256' | head -n1 || true)"

unset CASTFLOW_KEYSTORE_PASSWORD CASTFLOW_KEY_PASSWORD STORE_PASS KEY_PASS

echo "Release keystore generated:"
echo "  Path : $KEYSTORE_PATH"
echo "  Alias: $KEY_ALIAS"
if [[ -n "$FINGERPRINT" ]]; then
    echo "  Cert : $FINGERPRINT"
fi
if [[ -n "$BASE64_OUT" ]]; then
    echo "  B64  : $BASE64_OUT (chmod 600; delete after uploading to GitHub Secrets)"
fi
if [[ "$WRITE_LOCAL_PROPERTIES" -eq 1 ]]; then
    echo "  Local: ${REPO_ROOT}/android-client/keystore.properties (gitignored, chmod 600)"
fi

echo
echo "1. Configure GitHub Actions release secrets (never commit or paste secrets into git):"
if [[ -n "$BASE64_OUT" ]]; then
    echo "   gh secret set CASTFLOW_KEYSTORE_BASE64 --repo ${REPO_SLUG} < '${BASE64_OUT}'"
else
    echo "   base64 < '${KEYSTORE_PATH}' | tr -d '\\n' | gh secret set CASTFLOW_KEYSTORE_BASE64 --repo ${REPO_SLUG}"
fi
echo "   gh secret set CASTFLOW_KEY_ALIAS --repo ${REPO_SLUG} --body '${KEY_ALIAS}'"
echo "   gh secret set CASTFLOW_KEYSTORE_PASSWORD --repo ${REPO_SLUG}"
echo "   gh secret set CASTFLOW_KEY_PASSWORD --repo ${REPO_SLUG}"
echo "   (The last two commands prompt interactively without echoing your password.)"

echo
echo "2. Optional local signed release builds (untracked, ignored by .gitignore):"
echo "   Create android-client/keystore.properties with chmod 600:"
echo "     storeFile=${KEYSTORE_PATH}"
echo "     storePassword=<your-keystore-password>"
echo "     keyAlias=${KEY_ALIAS}"
echo "     keyPassword=<your-key-password>"
echo "   Then run from android-client/:"
echo "     ./gradlew assembleRelease -PrequireReleaseSigning=true"

echo
echo "3. Back up '${KEYSTORE_PATH}' and its password in a password manager."
echo "   Losing this keystore prevents in-place upgrades for installed Castflow users."
