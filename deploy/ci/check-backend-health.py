"""Exercise the production health command in the built runtime against UP and DOWN responses."""
import http.server
import json
import subprocess
import sys
import threading

image, config_file = sys.argv[1:]
with open(config_file, encoding="utf-8") as source:
    test = json.load(source)["services"]["backend"]["healthcheck"]["test"]
if test[0] == "CMD":
    command = test[1:]
elif test[0] == "CMD-SHELL":
    command = ["/bin/sh", "-c", test[1]]
else:
    raise SystemExit("Backend must have an executable health check")


class Health(http.server.BaseHTTPRequestHandler):
    status = "UP"

    def do_GET(self):
        self.send_response(200 if self.status == "UP" else 503)
        self.end_headers()
        self.wfile.write(json.dumps({"status": self.status}).encode())

    def log_message(self, *_args):
        pass


server = http.server.ThreadingHTTPServer(("127.0.0.1", 8080), Health)
thread = threading.Thread(target=server.serve_forever, daemon=True)
thread.start()
try:
    for status in ("UP", "DOWN"):
        Health.status = status
        result = subprocess.run(
            ["docker", "run", "--rm", "--network", "host", "--entrypoint", command[0], image, *command[1:]],
            timeout=20,
            check=False,
        )
        if (result.returncode == 0) != (status == "UP"):
            raise SystemExit(f"Production health command misclassified {status}")
    print("Backend runtime health command accepts UP and rejects DOWN")
finally:
    server.shutdown()
    server.server_close()
    thread.join()
