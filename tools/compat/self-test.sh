#!/usr/bin/env bash
# Self-check of the gate. Offline, about half a minute.
#   1. LibCompat against the JVM: a lib v1, a plugin compiled on it, and a lib v2 that breaks it in
#      every way the tool claims to see. The plugin RUNS on v2: each finding must match what the JVM
#      throws, and v1 must be silent.
#   2. gate.sh and fetch-stable.sh: whatever stops them from checking must refuse the release.
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
T="$(mktemp -d)"; trap 'rm -rf "$T"' EXIT
mkdir -p "$T"/{v1,v2}/net/exylia/lib/{demo/internal,api/demo} "$T"/plugin "$T"/server/org/{bukkit/event,jetbrains/annotations}
# What the library compiles against and neither jar carries.
echo 'package org.bukkit.event; public class Event { public String getEventName() { return "x"; } }' > "$T/server/org/bukkit/event/Event.java"
echo 'package org.bukkit; public class Thing { public static void old() { } }' > "$T/server/org/bukkit/Thing.java"
cat > "$T/server/org/jetbrains/annotations/ApiStatus.java" <<'J'
package org.jetbrains.annotations;
public class ApiStatus { public @interface Internal { } public @interface NonExtendable { } }
J
javac -d "$T/server/out" $(find "$T/server/org" -name '*.java')
mkdir -p "$T/api/build/api-1.21.1-R0.1-SNAPSHOT"; API="$T/api/build/api-1.21.1-R0.1-SNAPSHOT"
jar --create --file "$API/server.jar" -C "$T/server/out" .
cat > "$T/v1/net/exylia/lib/demo/Api.java" <<'J'
package net.exylia.lib.demo;
import java.lang.annotation.*;
import org.jetbrains.annotations.ApiStatus;
public class Api {
    public static final int LIMIT = 5;
    public int count;
    public static String gone() { return "x"; }
    public static String retyped() { return "x"; }
    public String instance() { return "x"; }
    public String hidden() { return "x"; }
    public String kept() { return "x"; }
    public record Pair(int a, int b) { }
    public enum Mode { ON, OFF }
    public sealed interface Shape permits Round, Square { }
    public record Round() implements Shape { }
    public record Square() implements Shape { }
    public interface Listener { void on(String s); }
    public static abstract class Base { public abstract int size(); public int grow() { return 1; } }
    public static void fire(Listener l) { l.on("x"); }
    public static void total(Base b) { b.size(); }
    public static class Removed { }
    @ApiStatus.Internal public static String rig() { return "x"; }
    @ApiStatus.Internal public static String unseen() { return "x"; }
    @ApiStatus.NonExtendable public interface Closed { void old(); }
    @ApiStatus.NonExtendable public interface Shut { void old(); }
    public static void close(Closed c) { c.old(); }
    @Retention(RetentionPolicy.RUNTIME) public @interface Tab { String kind() default "x"; }
    @Retention(RetentionPolicy.RUNTIME) public @interface Seen { }
    @Retention(RetentionPolicy.RUNTIME) public @interface Grown { }
}
J
cat > "$T/v2/net/exylia/lib/demo/Api.java" <<'J'
package net.exylia.lib.demo;
import java.lang.annotation.*;
import org.jetbrains.annotations.ApiStatus;
public class Api {
    public static final int LIMIT = 9;
    public final int count = 0;
    public static CharSequence retyped() { return "x"; }
    public static String instance() { return "x"; }
    String hidden() { return "x"; }
    public String kept() { return "x"; }
    public record Pair(int a, int b, int c) { }
    public enum Mode { ON, OFF, AUTO }
    public sealed interface Shape permits Round, Square, Star { }
    public record Round() implements Shape { }
    public record Square() implements Shape { }
    public record Star() implements Shape { }
    public interface Listener { void on(String s, int n); }
    public static abstract class Base { public abstract int size(); public abstract int depth(); public final int grow() { return 1; } }
    public static void fire(Listener l) { l.on("x", 1); }
    public static void total(Base b) { b.depth(); }
    @ApiStatus.NonExtendable public interface Closed { void old(); void fresh(); }
    @ApiStatus.NonExtendable public interface Shut { void old(); void fresh(); }
    public static void close(Closed c) { c.fresh(); }
    @Retention(RetentionPolicy.RUNTIME) public @interface Tab { String kind(); }
    @Retention(RetentionPolicy.CLASS) public @interface Seen { }
    @Retention(RetentionPolicy.RUNTIME) public @interface Grown { String need(); }
}
J
cat > "$T/plugin/P.java" <<'J'
import net.exylia.lib.demo.Api;
@Api.Tab @Api.Seen @Api.Grown
public class P {
    static class Mine extends Api.Base { public int size() { return 1; } }
    static class Grower extends Api.Base { public int size() { return 1; } public int grow() { return 2; } }
    static int mode(Api.Mode m) { return switch (m) { case ON -> 1; case OFF -> 2; }; }
    static int shape(Api.Shape s) { return switch (s) { case Api.Round r -> 1; case Api.Square q -> 2; }; }
    static void run(String what, Runnable r) {
        try { r.run(); System.out.println(what + " ok"); }
        catch (Throwable t) { System.out.println(what + " " + t.getClass().getSimpleName()); }
    }
    public static void main(String[] a) {
        run("kept", () -> new Api().kept());
        run("gone", () -> Api.gone());
        run("retyped", () -> Api.retyped());
        run("instance", () -> new Api().instance());
        run("hidden", () -> new Api().hidden());
        run("count", () -> new Api().count = 3);
        run("pair", () -> new Api.Pair(1, 2));
        run("lambda", () -> Api.fire(s -> { }));
        run("base", () -> Api.total(new Mine()));
        run("grower", () -> new Grower());
        run("internal", () -> net.exylia.lib.demo.internal.Inner.named());
        run("inherited", () -> new net.exylia.lib.demo.Child().inherited());
        run("removed", () -> new Api.Removed());
        run("getter", () -> new net.exylia.lib.demo.Won().getWinner());
        run("field", () -> new net.exylia.lib.demo.Won().score++);
        run("server", () -> new net.exylia.lib.demo.Won().getEventName());
        run("hooked", () -> new net.exylia.lib.demo.Hooked().inherited());
        run("rig", () -> Api.rig());
        run("closed", () -> Api.close(new Api.Closed() { public void old() { } }));
        run("default", () -> P.class.getAnnotation(Api.Tab.class).kind());
        run("retention", () -> P.class.getAnnotation(Api.Seen.class).annotationType());
        run("element", () -> { for (var m : Api.Grown.class.getDeclaredMethods()) try { m.invoke(P.class.getAnnotation(Api.Grown.class)); }
            catch (java.lang.reflect.InvocationTargetException e) { throw (RuntimeException) e.getCause(); } catch (IllegalAccessException e) { } });
        run("mode", () -> { for (Api.Mode m : Api.Mode.values()) mode(m); });
        run("shape", () -> { try { shape((Api.Shape) Class.forName("net.exylia.lib." + "demo.Api$Star".trim()).getConstructor().newInstance()); }
            catch (ReflectiveOperationException old) { shape(new Api.Round()); } });
    }
}
J
# Outside the API by name: what a plugin reaches anyway, and what the library may change freely.
cat > "$T/v1/net/exylia/lib/demo/internal/Inner.java" <<'J'
package net.exylia.lib.demo.internal;
public class Inner {
    public static String named() { return "x"; }
    public static String unnamed() { return "x"; }
}
J
sed 's/named()/moved()/' "$T/v1/net/exylia/lib/demo/internal/Inner.java" | sed '/unmoved/d' > "$T/v2/net/exylia/lib/demo/internal/Inner.java"
echo 'package net.exylia.lib.demo.internal; public class Parent { public String inherited() { return "x"; } }' \
  | tee "$T/v1/net/exylia/lib/demo/internal/Parent.java" > "$T/v2/net/exylia/lib/demo/internal/Parent.java"
echo 'package net.exylia.lib.demo; public class Child extends net.exylia.lib.demo.internal.Parent { }' > "$T/v1/net/exylia/lib/demo/Child.java"
echo 'package net.exylia.lib.demo; public class Child { }' > "$T/v2/net/exylia/lib/demo/Child.java"
echo 'package net.exylia.lib.api.demo; public interface Service { void old(); }' > "$T/v1/net/exylia/lib/api/demo/Service.java"
echo 'package net.exylia.lib.api.demo; public interface Service { void old(); void fresh(); }' > "$T/v2/net/exylia/lib/api/demo/Service.java"
echo 'package net.exylia.lib.demo; public interface Ours { void old(); }' > "$T/v1/net/exylia/lib/demo/Ours.java"
echo 'package net.exylia.lib.demo; public interface Ours { void old(); void fresh(); }' > "$T/v2/net/exylia/lib/demo/Ours.java"
# A type with a server ancestor: the ancestor is not in either jar and must not excuse what the library lost.
echo 'package net.exylia.lib.demo; public class Won extends org.bukkit.event.Event { public int score; public String getWinner() { return "x"; } }' > "$T/v1/net/exylia/lib/demo/Won.java"
echo 'package net.exylia.lib.demo; public class Won extends org.bukkit.event.Event { }' > "$T/v2/net/exylia/lib/demo/Won.java"
echo 'package net.exylia.lib.demo.internal; public class Hook extends org.bukkit.event.Event { public String inherited() { return "x"; } }' \
  | tee "$T/v1/net/exylia/lib/demo/internal/Hook.java" > "$T/v2/net/exylia/lib/demo/internal/Hook.java"
echo 'package net.exylia.lib.demo; public class Hooked extends net.exylia.lib.demo.internal.Hook { }' > "$T/v1/net/exylia/lib/demo/Hooked.java"
echo 'package net.exylia.lib.demo; public class Hooked extends org.bukkit.event.Event { }' > "$T/v2/net/exylia/lib/demo/Hooked.java"
for v in v1 v2; do find "$T/$v" -name '*.java' -print0 | xargs -0 javac -cp "$T/server/out" -d "$T/$v/out"; done
javac -cp "$T/v1/out:$T/server/out" -d "$T/plugin/out" "$T/plugin/P.java"
javac -d "$T/tool" "$HERE/LibCompat.java"
tool() { java -Xmx256m -cp "$T/tool" LibCompat "$@"; }
# KEEP_GOING=1 lists every failure instead of stopping at the first with its output.
failures=0
fail() {
  echo "FAIL: $1"; failures=$((failures + 1)); [ -z "${KEEP_GOING:-}" ] || return 0
  [ -z "${2:-}" ] || cat "$2"; exit 1
}
exits() { # <code> <what> <command...>
  local want=$1 what=$2 got=0; shift 2
  "$@" > "$T/said.txt" 2>&1 || got=$?
  [ "$got" = "$want" ] || fail "$what: exit $got, wanted $want" "$T/said.txt"
}
says() { grep -qF -- "$1" "$T/said.txt" || fail "did not say '$1'" "$T/said.txt"; }

# ---- 1. the tool against the JVM
exits 0 "link on the lib it was compiled against" tool link --warn --server "$API" "$T/v1/out" "$T/plugin/out"
! grep -v '^#' "$T/said.txt" || fail "findings on the lib it was compiled against"
java -cp "$T/v1/out:$T/server/out:$T/plugin/out" P > "$T/jvm1.txt"
! grep -v ' ok$' "$T/jvm1.txt" || fail "the fixture does not run on v1"
exits 4 "link on v2" tool link --warn --server "$API" "$T/v2/out" "$T/plugin/out"; cp "$T/said.txt" "$T/link.txt"
exits 4 "diff" tool diff "$T/v1/out" "$T/v2/out"; cp "$T/said.txt" "$T/diff.txt"
java -cp "$T/v2/out:$T/server/out:$T/plugin/out" P > "$T/jvm.txt"
[ "${1:-}" != -v ] || cat "$T/link.txt" "$T/diff.txt" "$T/jvm.txt"

breaks=0
expect() { # <what the JVM throws> <finding of link>
  grep -qx "$1" "$T/jvm.txt" || fail "JVM did not say '$1'" "$T/jvm.txt"
  grep -qF "$2" "$T/link.txt" || fail "link missed '$2'" "$T/link.txt"
  breaks=$((breaks + 1))
}
expect "gone NoSuchMethodError"                 'MISSING_METHOD net.exylia.lib.demo.Api#gone()'
expect "retyped NoSuchMethodError"              'MISSING_METHOD net.exylia.lib.demo.Api#retyped()'
expect "instance IncompatibleClassChangeError"  'MEMBER_BECAME_STATIC net.exylia.lib.demo.Api#instance()'
expect "hidden IllegalAccessError"              'MEMBER_NOT_ACCESSIBLE net.exylia.lib.demo.Api#hidden()'
expect "count IllegalAccessError"               'FIELD_BECAME_FINAL net.exylia.lib.demo.Api#count'
expect "pair NoSuchMethodError"                 'MISSING_METHOD net.exylia.lib.demo.Api$Pair#<init>(II)V'
expect "lambda AbstractMethodError"             'LAMBDA_MISSES_METHOD net.exylia.lib.demo.Api$Listener#on'
expect "base AbstractMethodError"               'ABSTRACT_NOT_IMPLEMENTED net.exylia.lib.demo.Api$Base#depth()I'
expect "grower IncompatibleClassChangeError"    'OVERRIDES_FINAL net.exylia.lib.demo.Api$Base#grow()I'
expect "removed NoClassDefFoundError"           'MISSING_CLASS net.exylia.lib.demo.Api$Removed'
expect "mode MatchException"                    'SWITCH_MISSES_CONSTANT net.exylia.lib.demo.Api$Mode#AUTO'
expect "shape MatchException"                   'SWITCH_MISSES_SUBTYPE net.exylia.lib.demo.Api$Star'
expect "internal NoSuchMethodError"             'MISSING_METHOD net.exylia.lib.demo.internal.Inner#named()'
expect "inherited NoSuchMethodError"            'MISSING_METHOD net.exylia.lib.demo.Child#inherited()'
expect "getter NoSuchMethodError"               'MISSING_METHOD net.exylia.lib.demo.Won#getWinner()'
expect "field NoSuchFieldError"                 'MISSING_FIELD net.exylia.lib.demo.Won#score:I'
expect "hooked NoSuchMethodError"               'MISSING_METHOD net.exylia.lib.demo.Hooked#inherited()'
expect "rig NoSuchMethodError"                  'MISSING_METHOD net.exylia.lib.demo.Api#rig()'
expect "closed AbstractMethodError"             'ABSTRACT_NOT_IMPLEMENTED net.exylia.lib.demo.Api$Closed#fresh()V'
grep -qx 'server ok' "$T/jvm.txt" && ! grep -q 'getEventName' "$T/link.txt" || fail "a method of the server itself was reported" "$T/link.txt"
exits 4 "link without the server API" tool link "$T/v1/out" "$T/plugin/out"; says '--server'
reads() { # <what the JVM throws> <finding of diff>: annotations leave no reference for link to follow
  grep -qx "$1" "$T/jvm.txt" || fail "JVM did not say '$1'" "$T/jvm.txt"
  grep -qF "BREAK   $2" "$T/diff.txt" || fail "diff missed '$2'" "$T/diff.txt"
  breaks=$((breaks + 1))
}
reads "default IncompleteAnnotationException"   'ANNOTATION_DEFAULT_REMOVED net.exylia.lib.demo.Api$Tab#kind()Ljava/lang/String;'
reads "retention NullPointerException"          'RETENTION_REDUCED net.exylia.lib.demo.Api$Seen'
reads "element IncompleteAnnotationException"   'ANNOTATION_ELEMENT_ADDED net.exylia.lib.demo.Api$Grown#need()Ljava/lang/String;'
found=0
for code in 'BREAK   METHOD_REMOVED net.exylia.lib.demo.Api#gone' 'BREAK   METHOD_REMOVED net.exylia.lib.demo.Api#retyped' \
    'BREAK   MEMBER_BECAME_STATIC' 'BREAK   ACCESS_REDUCED' 'BREAK   FIELD_FINAL' 'BREAK   RECORD_CONSTRUCTOR_REMOVED' \
    'BREAK   ABSTRACT_ADDED net.exylia.lib.demo.Api$Listener' 'BREAK   ABSTRACT_ADDED net.exylia.lib.demo.Api$Base' \
    'BREAK   METHOD_FINAL' 'BREAK   TYPE_REMOVED' 'BREAK   CONSTANT_CHANGED net.exylia.lib.demo.Api#LIMIT' \
    'BREAK   METHOD_REMOVED net.exylia.lib.demo.Child#inherited' \
    'BREAK   METHOD_REMOVED net.exylia.lib.demo.Won#getWinner' 'BREAK   FIELD_REMOVED net.exylia.lib.demo.Won#score' \
    'BREAK   METHOD_REMOVED net.exylia.lib.demo.Hooked#inherited' 'warn    ENUM_CONSTANT_ADDED' 'warn    SEALED_SUBTYPE_ADDED'; do
  grep -qF "$code" "$T/diff.txt" || fail "diff missed '$code'" "$T/diff.txt"
  found=$((found + 1))
done
! grep -q 'demo.internal.Inner' "$T/diff.txt" || fail "internals nobody names are not a promise" "$T/diff.txt"

# Taken AFTER the break, the list must still know who needed what.
tool used "$T/v2/out" "$T/plugin/out" > "$T/used.txt"
exits 4 "weighed diff" tool diff --used "$T/used.txt" "$T/v1/out" "$T/v2/out"
says 'warn    ABSTRACT_ADDED net.exylia.lib.demo.Ours#fresh()V'
says 'BREAK   ABSTRACT_ADDED net.exylia.lib.api.demo.Service#fresh()V'
says 'BREAK   METHOD_REMOVED net.exylia.lib.demo.internal.Inner#named()'
says 'BREAK   METHOD_REMOVED net.exylia.lib.demo.Api#rig()'
says 'BREAK   ABSTRACT_ADDED net.exylia.lib.demo.Api$Closed#fresh()V'
says 'warn    ABSTRACT_ADDED net.exylia.lib.demo.Api$Shut#fresh()V'
says 'BREAK   ANNOTATION_DEFAULT_REMOVED'; says 'BREAK   RETENTION_REDUCED'; says 'BREAK   ANNOTATION_ELEMENT_ADDED'
! grep -q 'Api#unseen' "$T/said.txt" || fail "an @Internal member no plugin names was judged" "$T/said.txt"
! grep -q 'Inner#unnamed' "$T/said.txt" || fail "an internal member no plugin names was judged" "$T/said.txt"
grep -A1 'METHOD_REMOVED net.exylia.lib.demo.Api#gone' "$T/said.txt" | grep -q 'used by 1 known' || fail "forgot who uses gone()" "$T/said.txt"
grep -A1 'BREAK   ABSTRACT_ADDED net.exylia.lib.demo.Api$Base' "$T/said.txt" | grep -q 'implemented by 1 known' || fail "implementer lost" "$T/said.txt"

# Exceptions: the exact line with a reason opens the gate, anything looser does not.
sed -n 's/^        or allow it: //p' "$T/said.txt" > "$T/allow.txt"
exits 0 "every break allowed" tool diff --used "$T/used.txt" --allow "$T/allow.txt" "$T/v1/out" "$T/v2/out"
exits 4 "one exception missing" tool diff --used "$T/used.txt" --allow <(sed 1d "$T/allow.txt") "$T/v1/out" "$T/v2/out"
exits 0 "stale exceptions" tool diff --allow "$T/allow.txt" "$T/v1/out" "$T/v1/out"; says 'STALE   METHOD_REMOVED net.exylia.lib.demo.Api#gone'
exits 3 "a wildcard" tool diff --allow <(echo 'METHOD_REMOVED net.exylia.lib.demo.*   # all of it') "$T/v1/out" "$T/v2/out"
exits 3 "no reason" tool diff --allow <(echo 'TYPE_REMOVED net.exylia.lib.demo.Api$Removed') "$T/v1/out" "$T/v2/out"
exits 3 "something that is not a jar" tool diff "$T/v1/out" <(echo nothing)

# ---- 2. the scripts: no answer is a no
cp "$HERE"/{gate.sh,fetch-stable.sh,LibCompat.java,check-compat.sh,CompatCheck.java} "$T/"
cp "$T/used.txt" "$T/consumers.used"; echo '# none' | tee "$T/server-allow.txt" > "$T/allowed-breaks.txt"
pack() { # <out.jar> <classes> <version> [api-version] [library]
  printf "name: ExyliaLib\nversion: '%s'\napi-version: '%s'\nlibraries:\n  # why\n  - 'a.b:c:1'\n  - '%s'\nauthors: [x]\n" \
    "$3" "${4:-1.21}" "${5:-d.e:f:1}" > "$T/plugin.yml"
  jar --create --file "$1" -C "$T" plugin.yml -C "$2" net
}
pack "$T/stable.jar" "$T/v1/out" 1.0.0
pack "$T/broken.jar" "$T/v2/out" 1.0.1
mkdir -p "$T/plus"; cp -r "$T/v1/out/net" "$T/plus/"
echo 'package net.exylia.lib.demo; public class Added { }' > "$T/Added.java"; javac -d "$T/plus" "$T/Added.java"
pack "$T/good.jar" "$T/plus" 1.0.1
gate() { "$T/gate.sh" "$@"; }
exits 0 "an additive release" gate "$T/good.jar" "$T/stable.jar"; says "PASS"
exits 1 "a breaking release" gate "$T/broken.jar" "$T/stable.jar"; says "REFUSED"

# What else a jar can stop doing for the servers that install it by themselves.
allows() { # <file> <line>: the exact line opens the gate, and only while it is needed
  echo "$2   # the reason" > "$T/$1"
}
pack "$T/newer.jar" "$T/plus" 1.0.1 1.21.4
exits 1 "a higher api-version" gate "$T/newer.jar" "$T/stable.jar"; says 'BREAK   API_VERSION_CHANGED plugin.yml#api-version:1.21->1.21.4'
allows allowed-breaks.txt 'API_VERSION_CHANGED plugin.yml#api-version:1.21->1.21.4'
exits 0 "an allowed api-version" gate "$T/newer.jar" "$T/stable.jar"
exits 0 "that line once released" gate "$T/good.jar" "$T/stable.jar"; says 'STALE   API_VERSION_CHANGED'
echo '# none' > "$T/allowed-breaks.txt"
pack "$T/drops.jar" "$T/plus" 1.0.1 1.21 d.e:f:2
exits 1 "a library at another version" gate "$T/drops.jar" "$T/stable.jar"; says 'BREAK   LIBRARY_CHANGED plugin.yml#libraries:d.e:f:1'; says 'now d.e:f:2'
pack "$T/gone.jar" "$T/plus" 1.0.1 1.21 d.e:g:1
exits 1 "a library gone from plugin.yml" gate "$T/gone.jar" "$T/stable.jar"; says 'BREAK   LIBRARY_REMOVED plugin.yml#libraries:d.e:f:1'
pack "$T/patch1.jar" "$T/v1/out" 1.0.0 1.21 d.e:f:1.2.3; pack "$T/patch2.jar" "$T/plus" 1.0.1 1.21 d.e:f:1.2.4
exits 0 "a patch of a library" gate "$T/patch2.jar" "$T/patch1.jar"; says 'LIBRARY_CHANGED plugin.yml#libraries:d.e:f:1.2.3'
pack "$T/rc17.jar" "$T/v1/out" 1.0.0 1.21 d.e:f:4.0.0-rc.17; pack "$T/rc18.jar" "$T/plus" 1.0.1 1.21 d.e:f:4.0.0-rc.18; pack "$T/final.jar" "$T/plus" 1.0.1 1.21 d.e:f:4.0.0
exits 1 "another pre-release of a library" gate "$T/rc18.jar" "$T/rc17.jar"; says 'BREAK   LIBRARY_CHANGED plugin.yml#libraries:d.e:f:4.0.0-rc.17'
exits 1 "a library leaving its pre-release" gate "$T/final.jar" "$T/rc17.jar"; says 'now d.e:f:4.0.0'
pack "$T/rc1.jar" "$T/v1/out" 1.0.0 1.21 d.e:f:4.0.0rc1; pack "$T/jre1.jar" "$T/v1/out" 1.0.0 1.21 d.e:f:33.0.0-jre; pack "$T/jre2.jar" "$T/plus" 1.0.1 1.21 d.e:f:33.0.1-jre
pack "$T/eap.jar" "$T/v1/out" 1.0.0 1.21 d.e:f:4.0.0-eap-4; pack "$T/stamp.jar" "$T/v1/out" 1.0.0 1.21 d.e:f:4.0.0-20240101.120000-3
exits 1 "an early-access build" gate "$T/final.jar" "$T/eap.jar"; exits 1 "a dated snapshot" gate "$T/final.jar" "$T/stamp.jar"
exits 1 "a pre-release without a dash" gate "$T/final.jar" "$T/rc1.jar"
exits 0 "a suffix that is no pre-release" gate "$T/jre2.jar" "$T/jre1.jar"
cp -r "$T/plus" "$T/java"; mkdir -p "$T/java/net/other"
# A shaded class counts too: byte 8 of a class file is the low half of its Java level.
cp "$T/v1/out/net/exylia/lib/demo/Ours.class" "$T/java/net/other/X.class"; printf '\x7f' | dd of="$T/java/net/other/X.class" bs=1 seek=7 conv=notrunc status=none
pack "$T/java.jar" "$T/java" 1.0.1
exits 1 "classes for a newer Java" gate "$T/java.jar" "$T/stable.jar"; says 'BREAK   JAVA_RAISED plugin.yml#java:'

# ---- the oldest server
cp -r "$T/plus" "$T/uses"; mkdir -p "$T/fresh/org/bukkit"
echo 'package org.bukkit; public class Thing { public static void old() { } public static void fresh() { } }' > "$T/fresh/org/bukkit/Thing.java"
echo 'package net.exylia.lib.demo; public class Uses { public static void go() { org.bukkit.Thing.old(); org.bukkit.Thing.fresh(); } }' > "$T/Uses.java"
javac -d "$T/fresh/out" "$T/fresh/org/bukkit/Thing.java"; javac -cp "$T/fresh/out" -d "$T/uses" "$T/Uses.java"
pack "$T/uses.jar" "$T/uses" 1.0.1
line='net.exylia.lib.demo.Uses: missing method org.bukkit.Thing.fresh()V'
exits 1 "code the oldest server lacks" gate "$T/uses.jar" "$T/stable.jar"; says "$line"
allows server-allow.txt "$line"
exits 0 "guarded code, allowed" gate "$T/uses.jar" "$T/stable.jar"
exits 0 "a guard that is gone" gate "$T/good.jar" "$T/stable.jar"; says "STALE   $line"
allows server-allow.txt 'net.exylia.lib.demo.Uses: missing method org.bukkit.Thing.other()V'
exits 1 "another method of an allowed class" gate "$T/uses.jar" "$T/stable.jar"
allows server-allow.txt 'net.exylia.lib.demo.Uses'
exits 3 "a whole class allowed" gate "$T/uses.jar" "$T/stable.jar"
echo "$line" > "$T/server-allow.txt"; exits 3 "a server exception with no reason" gate "$T/uses.jar" "$T/stable.jar"
rm "$T/server-allow.txt"; exits 3 "no list of server exceptions" gate "$T/good.jar" "$T/stable.jar"
echo '# none' > "$T/server-allow.txt"
mv "$API/server.jar" "$T/server.jar"; exits 3 "a server API with nothing in it" gate "$T/good.jar" "$T/stable.jar"
mv "$API" "$T/away"; exits 3 "a server API that cannot be fetched" gate "$T/good.jar" "$T/stable.jar"
mv "$T/away" "$API"; mv "$T/server.jar" "$API/"
mv "$T/CompatCheck.java" "$T/kept"; echo 'class CompatCheck { public static void main(String[] a) { throw new RuntimeException("bug"); } }' > "$T/CompatCheck.java"
exits 3 "a server check that crashes" gate "$T/good.jar" "$T/stable.jar"; mv "$T/kept" "$T/CompatCheck.java"

exits 3 "no baseline" gate "$T/good.jar" "$T/nowhere.jar"
: > "$T/empty.jar"; exits 3 "an empty baseline" gate "$T/good.jar" "$T/empty.jar"
exits 3 "the same file twice" gate "$T/good.jar" "$T/good.jar"
head -c 700 "$T/stable.jar" > "$T/cut.jar"; exits 3 "a truncated baseline" gate "$T/good.jar" "$T/cut.jar"
printf "name: ExyliaLib\nversion: '1.0.0'\n" > "$T/plugin.yml"
jar --create --file "$T/bare.jar" -C "$T" plugin.yml
exits 3 "a baseline with no classes" gate "$T/good.jar" "$T/bare.jar"; says "no library classes"
exits 3 "a candidate with no classes" gate "$T/bare.jar" "$T/stable.jar"
mkdir -p "$T/bad/net/exylia/lib"; echo 'not bytecode' > "$T/bad/net/exylia/lib/X.class"; pack "$T/bad.jar" "$T/bad" 1.0.1
exits 3 "an unparsable class" gate "$T/bad.jar" "$T/stable.jar"; says "cannot parse"
mkdir -p "$T/few/net/exylia/lib/demo"; cp "$T/v1/out/net/exylia/lib/demo/Ours.class" "$T/few/net/exylia/lib/demo/"; pack "$T/few.jar" "$T/few" 1.0.0
exits 3 "a baseline with half the library missing" gate "$T/good.jar" "$T/few.jar"; says "incomplete"
: > "$T/consumers.used"; exits 3 "an empty list of users" gate "$T/good.jar" "$T/stable.jar"
rm "$T/consumers.used"; exits 3 "no list of users" gate "$T/good.jar" "$T/stable.jar"
cp "$T/used.txt" "$T/consumers.used"
mv "$T/LibCompat.java" "$T/kept"; exits 3 "no tool" gate "$T/good.jar" "$T/stable.jar"
echo 'class LibCompat { public static void main(String[] a) { throw new RuntimeException("bug"); } }' > "$T/LibCompat.java"
exits 3 "a tool that crashes" gate "$T/good.jar" "$T/stable.jar"
mv "$T/kept" "$T/LibCompat.java"

mkdir -p "$T/bin" "$T/assets"
cat > "$T/bin/gh" <<'G'
#!/usr/bin/env bash
if [ "$1" = api ]; then [ "${GH_FAKE:-}" != offline ] || exit 1; echo "${GH_TAG-v1.0.0}"; exit 0; fi
[ "${GH_FAKE:-}" != nodownload ] || exit 1
while [ $# -gt 0 ]; do [ "$1" != --dir ] || out=$2; shift; done
cp "$GH_ASSETS"/* "$out"/
G
chmod +x "$T/bin/gh"; export GH_ASSETS="$T/assets" PATH="$T/bin:$PATH"
cp "$T/stable.jar" "$T/assets/ExyliaLib-1.0.0.jar"
(cd "$T/assets" && sha256sum ExyliaLib-1.0.0.jar > ExyliaLib-1.0.0.jar.sha256)
fetch() { "$T/fetch-stable.sh" "$T/got"; }
exits 0 "a good download" fetch; says "$T/got/ExyliaLib-1.0.0.jar"
GH_FAKE=offline exits 1 "GitHub not answering" fetch
GH_FAKE=nodownload exits 1 "a failed download" fetch
GH_TAG='' exits 3 "no stable release" fetch
GH_TAG=dev-v1.0.0 exits 3 "a tag that is not stable" fetch
echo x >> "$T/assets/ExyliaLib-1.0.0.jar"; exits 1 "a corrupt download" fetch

[ $failures = 0 ] || { echo "$failures failures"; exit 1; }
echo "ok: $breaks breakages confirmed by the JVM, $found kinds found by diff, silent on v1, every failure refuses"
