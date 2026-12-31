"""Run the compiled JUnit suite directly when the Windows Gradle test worker cannot load JUnit."""
from pathlib import Path
import os
import subprocess
import sys

sys.stdout.reconfigure(encoding="utf-8")
root = Path(__file__).resolve().parents[1]
tests = root / "app/build/intermediates/javac/debugUnitTest/compileDebugUnitTestJavaWithJavac/classes"
main = root / "app/build/intermediates/javac/debug/compileDebugJavaWithJavac/classes"
java_home = os.environ.get("JAVA_HOME")
sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
if not java_home or not sdk:
    raise SystemExit("Set JAVA_HOME (JDK 17) and ANDROID_HOME (SDK 36) first.")
jars = [root / "app/build/jvm-test-libs" / name for name in
        ["junit-4.13.2.jar", "hamcrest-core-1.3.jar", "json-20250517.jar"]]
android = Path(sdk) / "platforms/android-36/android.jar"
for item in [tests, main, android, *jars]:
    if not item.exists():
        raise SystemExit("Missing build/test dependency: " + str(item))
classes = sorted(".".join(path.relative_to(tests).with_suffix("").parts)
                 for path in tests.rglob("*Test.class") if "$" not in path.name)
if not classes:
    raise SystemExit("No compiled tests; run prepareJvmTests first.")
classpath = os.pathsep.join(map(str, [tests, main, *jars, android]))
os.chdir(root)
result = subprocess.run([str(Path(java_home) / "bin" / ("java.exe" if os.name == "nt" else "java")), "-cp", classpath,
                         "org.junit.runner.JUnitCore", *classes])
raise SystemExit(result.returncode)
