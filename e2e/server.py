#!/usr/bin/env python3
"""Stand-in for a Supabase project in the emulator test.

It answers the two endpoints the apps use and runs the real migration's functions on a local
PostgreSQL. For tests only: an access token is simply the user's id.

Usage: server.py DATABASE PORT CERTIFICATE KEY
"""
import json
import re
import ssl
import subprocess
import sys
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

DATABASE = sys.argv[1]
API_KEY = "e2e"
passwords = {}  # email -> (user id, password)


def literal(value):
    if value is None:
        return "null"
    text = json.dumps(value) if isinstance(value, (dict, list, bool)) else str(value)
    return "'" + text.replace("'", "''") + "'"


def sql(query):
    return subprocess.run(
        ["psql", "-qAtX", "-v", "ON_ERROR_STOP=1", "-v", "VERBOSITY=terse", "-d", DATABASE],
        input=query, capture_output=True, encoding="utf-8",
    )


def session(user):
    return {"access_token": user, "refresh_token": user, "expires_in": 3600, "token_type": "bearer"}


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def answer(self, status, body):
        data = body.encode() if isinstance(body, str) else json.dumps(body).encode()
        print(self.path, status, "" if status == 200 else data.decode(), flush=True)
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers.get("Content-Length") or 0)) or "{}")
        if self.headers.get("apikey") != API_KEY:
            return self.answer(401, {"message": "Invalid API key"})
        if self.path == "/auth/v1/signup":
            return self.sign_up(body)
        if self.path == "/auth/v1/token?grant_type=password":
            user, password = passwords.get(body["email"], (None, None))
            if user is None or password != body["password"]:
                return self.answer(400, {"error_code": "invalid_credentials"})
            return self.answer(200, session(user))
        if self.path == "/auth/v1/token?grant_type=refresh_token":
            return self.answer(200, session(body["refresh_token"]))
        function = re.fullmatch(r"/rest/v1/rpc/([a-z_]+)", self.path)
        if function:
            return self.call(function[1], body)
        return self.answer(404, {"message": "not found"})

    def sign_up(self, body):
        user = str(uuid.uuid4())
        if sql(f"insert into auth.users (id, email) values ({literal(user)}, {literal(body['email'])})").returncode:
            return self.answer(200, {"id": user, "identities": []})
        passwords[body["email"]] = (user, body["password"])
        return self.answer(200, session(user))

    def call(self, function, arguments):
        user = (self.headers.get("Authorization") or "").removeprefix("Bearer ")
        named = ", ".join(f"{name} => {literal(value)}" for name, value in arguments.items() if name.isidentifier())
        result = sql(
            f"set role {'authenticated' if user else 'anon'};"
            f"set request.jwt.claim.sub = {literal(user)};"
            f"select public.{function}({named});"
        )
        if result.returncode:
            message = result.stderr.strip().split("ERROR:  ")[-1]
            return self.answer(403 if "permission denied" in message else 400, {"code": "P0001", "message": message})
        return self.answer(200, result.stdout.strip())


server = ThreadingHTTPServer(("127.0.0.1", int(sys.argv[2])), Handler)
context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
context.load_cert_chain(sys.argv[3], sys.argv[4])
# The handshake then happens in each request's own thread, so a stalled client blocks nobody.
server.socket = context.wrap_socket(server.socket, server_side=True, do_handshake_on_connect=False)
server.serve_forever()
