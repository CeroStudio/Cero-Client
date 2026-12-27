#!/usr/bin/env python3
import os
import subprocess
import sys
import tempfile
import time

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "tools", "build"))

from logger import step, ok, info, warn_, fail_, C_BOLD, C_GREEN, C_RESET
import check_deps
import prepare_dirs
import build_agent
import build_bootstrapper
import build_husk
import package_assets
import build_launcher
import finalize

def run_together(*names):
    """Runs modules of tools/build at the same time, and prints what each one says at the end."""
    code = "import sys; sys.path.insert(0, sys.argv[1]); __import__(sys.argv[2]).run()"
    tools = os.path.join(os.path.dirname(os.path.abspath(__file__)), "tools", "build")
    started = []
    for name in names:
        output = tempfile.TemporaryFile()
        process = subprocess.Popen([sys.executable, "-u", "-c", code, tools, name], stdout=output, stderr=subprocess.STDOUT)
        started.append((name, process, output))
    failed = [name for name, process, _ in started if process.wait() != 0]
    # Those that failed come last, so that the end of the log says why.
    for name, _, output in sorted(started, key=lambda part: part[0] in failed):
        sys.stdout.flush()
        output.seek(0)
        sys.stdout.buffer.write(output.read())
        sys.stdout.flush()
    if failed:
        fail_("Failed: " + ", ".join(failed))

def main():
    start_time = time.time()
    
    step("CeroClient Build Pipeline")
    
    try:
        check_deps.run()
        prepare_dirs.run()
        if os.environ.get("CI"):
            run_together("build_agent", "build_bootstrapper", "build_husk")
        else:
            # One at a time: together, they need several GB of memory.
            build_agent.run()
            build_bootstrapper.run()
            build_husk.run()
        package_assets.run()
        build_launcher.run()
        finalize.run()
        
        duration = time.time() - start_time
        print(f"\n{C_BOLD}{C_GREEN}Build finished successfully in {duration:.2f}s !{C_RESET}\n")
        
    except SystemExit as e:
        sys.exit(e.code)
    except Exception as e:
        fail_(f"Unexpected error: {e}")

if __name__ == "__main__":
    main()