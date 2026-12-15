"""Pair ReadMe or create one read-only PAT on an existing HealthQuery server."""

import argparse
import getpass
import sys
import warnings
from urllib.parse import urlsplit

import httpx


def https_origin(value):
    try:
        url = urlsplit(value)
        port = url.port
    except ValueError:
        raise argparse.ArgumentTypeError("Invalid HTTPS address.") from None
    if (
        url.scheme != "https"
        or not url.hostname
        or port == 0
        or url.path not in ("", "/")
        or any(ch in value for ch in "@?#\\")
        or any(ch.isspace() for ch in value)
    ):
        raise argparse.ArgumentTypeError("Use only the HTTPS origin, e.g. https://health.example.com")
    return "https://" + url.netloc


def run(client, origin, reader):
    login = client.post("/api/auth/login", json={"password": getpass.getpass("Admin password: ")})
    login.raise_for_status()
    if login.json().get("authenticated") is not True:
        raise SystemExit("Login failed. Check that /api/ reaches HealthQuery.")
    try:
        if reader is None:
            reply = client.post("/api/devices/enrollment-tokens", json={"server_url": origin})
            reply.raise_for_status()
            link = reply.json()["pairing_url"]
            if not link.startswith(origin + "/pair/android#token="):
                raise SystemExit("Unexpected pairing origin. Check HEALTHQUERY_PUBLIC_URL.")
            print("ReadMe pairing link (one use, 5 min):", link)
        else:
            reply = client.post("/api/mcp/credentials", json={"name": reader, "scopes": ["health:read"]})
            reply.raise_for_status()
            result = reply.json()
            print("Streamable HTTP:", origin + "/mcp")
            print("Credential ID:", result["credential"]["id"])
            print("Read-only PAT (shown once):", result["token"])
    finally:
        try:
            client.post("/api/auth/logout", json={}).raise_for_status()
        except httpx.HTTPError:
            print("Logout failed. The session may remain valid until expiry.", file=sys.stderr)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("origin", type=https_origin, help="HealthQuery HTTPS origin without /mcp")
    parser.add_argument("--reader", help="Create a new PAT for this reader instead of pairing a phone")
    args = parser.parse_args()
    if args.reader is not None and not 1 <= len(args.reader.strip()) <= 120:
        parser.error("Reader name must contain 1 to 120 characters.")
    if not (sys.stdin.isatty() and sys.stdout.isatty()):
        parser.error("Use a private interactive terminal without output redirection.")
    warnings.simplefilter("error", getpass.GetPassWarning)
    try:
        with httpx.Client(
            base_url=args.origin, headers={"Origin": args.origin}, timeout=15, follow_redirects=False
        ) as client:
            run(client, args.origin, args.reader)
    except httpx.HTTPStatusError as exc:
        raise SystemExit(f"{exc.request.url.path} returned HTTP {exc.response.status_code}.") from None
    except httpx.RequestError:
        raise SystemExit("Connection failed. Check the HTTPS address, certificate and proxy.") from None
    except (ValueError, KeyError, AttributeError, TypeError):
        raise SystemExit("Unexpected response. Check that /api/ reaches HealthQuery directly.") from None
    except (getpass.GetPassWarning, EOFError, KeyboardInterrupt):
        raise SystemExit("Stopped. Use an interactive terminal that supports hidden password entry.") from None


if __name__ == "__main__":
    main()
