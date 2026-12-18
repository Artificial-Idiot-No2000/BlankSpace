"""Compile only a separate, test-only Android Instrumentation. Never installs it."""
from pathlib import Path
import os
import subprocess
import zipfile
HERE=Path(__file__).resolve().parent
WORK=HERE.parents[1]/"app/build/sensor-check"

def compile_adapter(name,extras=(), *, android_jar=None):
    out = WORK/(("classes-probe-" if extras else "classes-app-")+name)
    out.mkdir(exist_ok=True,parents=True)
    BUILD = WORK.parent
    cache = Path.home()/".gradle/caches/modules-2/files-2.1"
    base = BUILD/"tmp/kotlin-classes/contour"
    def jar(group, name, version):
        return next((cache/group/name/version).glob(f"*/{name}-{version}.jar"))
    kt = "org.jetbrains.kotlin"
    stdlib = jar(kt, "kotlin-stdlib", "2.0.21")
    compiler = os.pathsep.join(map(str, [
        jar(kt, "kotlin-compiler-embeddable", "2.0.0"), stdlib,
        jar(kt, "kotlin-script-runtime", "2.0.0"), jar(kt, "kotlin-reflect", "2.0.21"),
        jar("org.jetbrains", "annotations", "13.0"),
        jar("org.jetbrains.intellij.deps", "trove4j", "1.0.20200330"),
        jar("org.jetbrains.kotlinx", "kotlinx-coroutines-core-jvm", "1.9.0")]))
    coroutines = jar("org.jetbrains.kotlinx", "kotlinx-coroutines-core-jvm", "1.9.0")
    cp = os.pathsep.join(map(str, [out, base, stdlib, coroutines]))
    if android_jar is not None:
        cp += os.pathsep + str(android_jar)
    java = ["java", "-Xmx460m", "-XX:ActiveProcessorCount=1", "-Dfile.encoding=UTF-8"]
    subprocess.run([*java,"-cp",compiler,"org.jetbrains.kotlin.cli.jvm.K2JVMCompiler",
                    "-jvm-target","17","-no-stdlib","-no-reflect","-classpath",cp,
                    "-Xfriend-paths="+str(base),"-d",str(out),str(HERE/(name+".kt")),*map(str,extras)],check=True)
    return [*java,"-cp",cp,"com.blankcanvas.spatial."+name+"Kt"]

def build():
    sdk = Path(os.environ.get("ANDROID_HOME") or Path(os.environ["LOCALAPPDATA"])/"Android/Sdk")
    android = sdk / "platforms/android-35/android.jar"
    bt = sdk/"build-tools/35.0.0"
    out = WORK/"sensor-probe"
    out.mkdir(exist_ok=True, parents=True)
    compile_adapter("SensorProbe",android_jar=android)
    classes = list((WORK/"classes-app-SensorProbe/com/blankcanvas/spatial").glob("SensorProbe*.class"))
    assert classes
    manifest = out/"AndroidManifest.xml"
    manifest.write_text('''<manifest xmlns:android="http://schemas.android.com/apk/res/android"
        package="com.blankcanvas.spatial.contour.scanprobe">
        <uses-sdk android:minSdkVersion="34" android:targetSdkVersion="35" />
        <application android:testOnly="true" android:hasCode="true" android:label="白界传感器验证"/>
        <instrumentation android:name="com.blankcanvas.spatial.SensorProbe"
            android:targetPackage="com.blankcanvas.spatial.contour" />
    </manifest>''',encoding="utf8")
    def run(*args):
        subprocess.run(list(map(str,args)),check=True)
    run(bt/"d8.bat","--min-api",34,"--lib",android,"--output",out,*classes)
    raw=out/"raw.apk"
    run(bt/"aapt2.exe","link","--manifest",manifest,"-I",android,"-o",raw)
    with zipfile.ZipFile(raw,"a") as z:
        z.write(out/"classes.dex","classes.dex",compress_type=zipfile.ZIP_DEFLATED)
    run(bt/"zipalign.exe","-f","4",raw,out/"aligned.apk")
    run(bt/"apksigner.bat","sign","--ks",Path.home()/".android/debug.keystore",
        "--ks-pass","pass:android","--ks-key-alias","androiddebugkey","--out",out/"probe.apk",out/"aligned.apk")
    run(bt/"apksigner.bat","verify",out/"probe.apk")

if __name__=="__main__":
    build()
