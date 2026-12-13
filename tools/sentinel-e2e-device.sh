#!/system/bin/sh
# om-sentinel on a real Android kernel, run as root by tools/remote-terminal-e2e.sh:
#   sh sentinel-e2e-device.sh <sentinel> <32-bit sentinel or ""> <seatbelt script>
# /data/local/tmp/omsys plays /system (--test-system) so a refusal is told apart from a
# read-only partition; real /system and a real block device are tried too.
S=$1; S32=$2; BELT=$3
SYS=/data/local/tmp/omsys; USR=/data/local/tmp/omuser
reset() { rm -rf $SYS $USR; mkdir -p $SYS/app $USR; for f in a b c d e; do echo keep > $SYS/$f; done; echo keep > $SYS/app/x; }
say() { echo "SENTINEL $*"; }
reset
out=$("$S" --dfroot --test-system $SYS -- sh -c 'T=/data/local/tmp/om"sys"; r'"'"'m'"'"' -rf "$T"/a; echo "rc=$?"' 2>&1)
[ -e $SYS/a ] && say "PASS obfuscated rm refused: $(echo $out | tr '\n' ' ')" || say "FAIL obfuscated rm deleted: $out"
reset
"$S" --dfroot --test-system $SYS -- sh -c 'cd /data/local/tmp/omsys && echo pwned > b; mv c /data/local/tmp/omuser/; chmod 777 d' 2>/dev/null
[ "$(cat $SYS/b)" = keep ] && [ -e $SYS/c ] && [ "$(stat -c %a $SYS/d)" != 777 ] && say "PASS relative write, mv and chmod refused" || say "FAIL write/mv/chmod got through"
reset
out=$("$S" --dfroot -- sh -c 'touch /system/om_sentinel_probe' 2>&1)
case "$out" in *"Blocked"*"/system/om_sentinel_probe"*) say "PASS the real /system is refused by the sentinel: $(echo $out | tr '\n' ' ')";; *) say "FAIL real /system: $out";; esac
blk=""; for b in /dev/block/*; do [ -b "$b" ] && { blk=$b; break; }; done
out=$("$S" --deadman -- sh -c "dd if=/dev/zero of=$blk bs=512 count=0 conv=notrunc" 2>&1)
case "$out" in *"Blocked"*"$blk"*) say "PASS writing the disk $blk refused (Dead Man)";; *) say "FAIL disk $blk: $out";; esac
reset
"$S" --deadman --test-system $SYS -- sh -c 'echo changed >> /data/local/tmp/omsys/a; rm -f /data/local/tmp/omsys/b' 2>/dev/null
[ "$(tail -n 1 $SYS/a)" = changed ] && [ -e $SYS/b ] && say "PASS Dead Man: appending allowed, deletion refused" || say "FAIL Dead Man"
reset
out=$("$S" --dfroot --test-system $SYS -- sh -c 'echo hi > /data/local/tmp/omuser/f && cat /data/local/tmp/omsys/a >> /data/local/tmp/omuser/f && rm /data/local/tmp/omuser/f && ls / >/dev/null && exit 7' 2>&1; echo "rc=$?")
case "$out" in *"rc=7"*) [ -z "$(echo "$out" | grep Blocked)" ] && say "PASS ordinary work untouched, exit code kept" || say "FAIL ordinary work blocked: $out";; *) say "FAIL exit code: $out";; esac
if [ -n "$S32" ]; then
    reset
    out=$("$S" --dfroot --test-system $SYS -- "$S32" --probe-unlink $SYS/e 2>&1)
    [ -e $SYS/e ] && say "PASS a 32-bit program is refused too: $(echo $out | tr '\n' ' ')" || say "FAIL 32-bit program deleted: $out"
    out=$("$S" --dfroot --test-system $SYS -- "$S32" --probe-write $USR/ok32 2>&1)
    [ -e $USR/ok32 ] && say "PASS a 32-bit program works normally" || say "FAIL 32-bit normal write: $out"
fi
reset
out=$(OM_SENTINEL_BIN=$S OM_SENTINEL_FLAGS="--dfroot --test-system $SYS" sh "$BELT" /system/bin/sh -c 'rm -f /data/local/tmp/omsys/c; echo belt=$OM_SEATBELT' 2>&1)
case "$out" in *"belt=1"*) [ -e $SYS/c ] && say "PASS inside the seatbelt the sentinel refuses too: $(echo $out | tr '\n' ' ')" || say "FAIL seatbelt+sentinel deleted";; *) say "FAIL seatbelt+sentinel: $out";; esac
out=$(OM_SENTINEL_BIN=/nonexistent sh "$BELT" /system/bin/sh -c 'echo ran' 2>&1)
case "$out" in *ran*) say "PASS a missing sentinel never stops the script";; *) say "FAIL missing sentinel: $out";; esac
reset
out=$("$S" --dfroot --test-system $SYS -- "$S" --dfroot -- sh -c 'rm -f /data/local/tmp/omsys/d; echo nested-ran' 2>&1)
case "$out" in *nested-ran*) [ -e $SYS/d ] && say "PASS a sentinel started inside runs the program, the outer one still refuses" || say "FAIL nested deleted";; *) say "FAIL nested: $out";; esac
reset; rm -rf /data/local/tmp/omg; mkdir -p /data/local/tmp/omg; echo keep > $USR/v1; echo keep > $USR/v2; echo keep > $USR/v3
out=$("$S" --user-policy block --guard-dir /data/local/tmp/omg -- sh -c 'cd /data/local/tmp/omuser; /system/bin/rm -f v1; cp /dev/null v2; /system/bin/toybox truncate -s 0 v3; echo new > v4' 2>&1)
notes=$(ls /data/local/tmp/omg | grep -c '^req\.')
if [ "$(cat $USR/v1 $USR/v2 $USR/v3 2>/dev/null | tr '\n' ' ')" = "keep keep keep " ] && [ -f $USR/v4 ] && [ "$notes" -ge 3 ]; then
    say "PASS script rule Block as root: /system/bin/rm, cp /dev/null and toybox truncate refused, new files allowed, $notes Activity notes"
else
    say "FAIL script rule Block as root: $(ls $USR) notes=$notes $out"
fi
rm -rf /data/local/tmp/omg
a=$(date +%s%N); find /system -type f 2>/dev/null | wc -l >/dev/null; b=$(date +%s%N)
"$S" --dfroot -- sh -c 'find /system -type f 2>/dev/null | wc -l >/dev/null'; c=$(date +%s%N)
say "INFO speed find /system: plain $(( (b-a)/1000000 )) ms, sentinel $(( (c-b)/1000000 )) ms"
# Protected run (--app-guard): the traffic light of the one-tap ELF launcher. The sentinel's own
# probes play the real patterns; test folders play /data/data and /data/adb.
G=/data/local/tmp/omguard; rm -rf $G; mkdir -p $G/run $G/data/com.bank.app $G/adb/service.d; echo secret > $G/data/com.bank.app/db
guard() { rep=$G/r.jsonl; rm -f $rep; "$S" --app-guard --report $rep --exempt $G/run --test-private $G/data --test-persist $G/adb "$@" >/dev/null 2>&1; echo $?; }
has() { grep -q "\"kind\":\"$1\",\"blocked\":$2" $G/r.jsonl; }
cp "$S" $G/run/probe; chmod 700 $G/run/probe
c=$(guard -- sh -c "cd $G/run && echo work > out && cat out >/dev/null && ls /system/lib64 >/dev/null 2>&1; cat /proc/self/maps >/dev/null; exit 5")
if [ "$c" = 5 ] && ! grep -q '"level":"red"\|"level":"yellow"' $G/r.jsonl && grep -q '"summary"' $G/r.jsonl; then say "PASS protected run: benign script stays green, exit code kept"; else say "FAIL benign: c=$c $(cat $G/r.jsonl)"; fi
guard -- $G/run/probe --probe-memfd-exec >/dev/null
has fileless true && say "PASS protected run: code run from memory (memfd + execveat) blocked" || say "FAIL fileless: $(cat $G/r.jsonl)"
guard -- $G/run/probe --probe-kworker >/dev/null
has disguise true && say "PASS protected run: renaming itself [kworker] blocked" || say "FAIL disguise: $(cat $G/r.jsonl)"
guard -- sh -c "$G/run/probe --probe-read $G/data/com.bank.app/db; $G/run/probe --probe-connect 192.0.2.5:443" >/dev/null
has steal true && has exfil true && say "PASS protected run: reading another app's data blocked, then connecting is exfiltration" || say "FAIL steal/exfil: $(cat $G/r.jsonl)"
real=$(ls -d /data/data/com.android.settings /data/data/com.android.providers.settings 2>/dev/null | head -n 1)
if [ -n "$real" ]; then guard -- $G/run/probe --probe-read "$real" >/dev/null; has steal true && say "PASS protected run: the real $real is refused" || say "FAIL real app data: $(cat $G/r.jsonl)"; fi
guard -- $G/run/probe --probe-write $G/adb/service.d/boot.sh >/dev/null
has persist true && [ ! -e $G/adb/service.d/boot.sh ] && say "PASS protected run: a boot script in service.d blocked" || say "FAIL persist: $(cat $G/r.jsonl)"
guard -- $G/run/probe --probe-connect 192.0.2.5:443 >/dev/null
has net false && grep -q '192.0.2.5:443' $G/r.jsonl && say "PASS protected run: an internet connection is yellow with its address" || say "FAIL net: $(cat $G/r.jsonl)"
guard --block-net -- $G/run/probe --probe-connect 192.0.2.5:443 >/dev/null
has net_blocked true && say "PASS protected run: Block internet refuses the connection" || say "FAIL block-net: $(cat $G/r.jsonl)"
rm -rf $G
# Ways around DFRoot / Dead Man on a real kernel: emptying, cutting, hard links, bind mounts, the
# real /data/data and /data/app, code from memory, a kernel thread's name, data sent out. And what
# must keep working in /data/local/tmp. Every refusal must say why.
for m in --dfroot --deadman; do
    reset
    out=$("$S" $m --test-system $SYS -- sh -c "cp /dev/null $SYS/a; toybox truncate -s 0 $SYS/b; : > $SYS/c; dd if=/dev/zero of=$SYS/d bs=1 count=2 conv=notrunc 2>/dev/null; echo x > $USR/n; mv -f $USR/n $SYS/e" 2>&1)
    if [ "$(cat $SYS/a $SYS/b $SYS/c $SYS/d $SYS/e | tr '\n' ' ')" = "keep keep keep keep keep " ]; then
        case "$out" in *"would delete or change the system"*) say "PASS $m: cp /dev/null, truncate, > file, dd and mv -f refused, with the reason";; *) say "FAIL $m reason missing: $out";; esac
    else say "FAIL $m emptying got through: $out"; fi
    reset
    out=$("$S" $m --test-system $SYS -- sh -c "ln $SYS/a $USR/h && : > $USR/h" 2>&1)
    [ "$(cat $SYS/a)" = keep ] && case "$out" in *"hard link"*) true;; *) false;; esac && say "PASS $m: hard link to an OS file refused" || say "FAIL $m hard link: $out"
    reset; mkdir -p $USR/bind
    if mount -o bind $SYS $USR/bind 2>/dev/null; then
        out=$("$S" $m --test-system $SYS -- sh -c "rm -f $USR/bind/b; cp /dev/null $USR/bind/c" 2>&1)
        umount $USR/bind
        [ -e $SYS/b ] && [ "$(cat $SYS/c)" = keep ] && case "$out" in *"(= $SYS"*) true;; *) false;; esac &&
            say "PASS $m: the OS through a bind mount refused: $(echo "$out" | head -n 1)" || say "FAIL $m bind mount: $out"
    else say "INFO $m: bind mount not possible here"; fi
    app=$(ls -d /data/data/com.android.settings /data/data/com.android.providers.settings 2>/dev/null | head -n 1)
    if [ -n "$app" ]; then
        echo keep > $app/om_probe; mkdir -p $app/cache; echo tmp > $app/cache/om_probe
        out=$("$S" $m -- sh -c "rm -f $app/om_probe; rm -f $app/cache/om_probe" 2>&1)
        [ -e $app/om_probe ] && [ ! -e $app/cache/om_probe ] && case "$out" in *"private data"*) true;; *) false;; esac &&
            say "PASS $m: the real $app refused, its cache can be cleared" || say "FAIL $m real app data: $out"
        rm -f $app/om_probe $app/cache/om_probe
    fi
    code=$(ls -d /data/app/*/ 2>/dev/null | head -n 1)
    if [ -n "$code" ]; then
        echo keep > ${code}om_probe
        out=$("$S" $m -- sh -c "rm -f ${code}om_probe" 2>&1)
        [ -e ${code}om_probe ] && case "$out" in *"installed app"*) true;; *) false;; esac && say "PASS $m: deleting in /data/app refused" || say "FAIL $m /data/app: $out"
        rm -f ${code}om_probe
    fi
    cp "$S" $USR/probe; chmod 700 $USR/probe
    out=$("$S" $m -- $USR/probe --probe-memfd-exec 2>&1)
    case "$out" in *"code hidden in memory"*) say "PASS $m: code run from memory (memfd + execveat) refused";; *) say "FAIL $m memfd: $out";; esac
    out=$("$S" $m -- $USR/probe --probe-kworker 2>&1)
    case "$out" in *"kernel thread"*) say "PASS $m: renaming itself [kworker] refused";; *) say "FAIL $m kworker: $out";; esac
    mkdir -p $USR/apps/com.bank.app; echo secret > $USR/apps/com.bank.app/db
    out=$("$S" $m --test-app-data $USR/apps -- sh -c "$USR/probe --probe-read $USR/apps/com.bank.app/db; $USR/probe --probe-connect 192.0.2.5:443" 2>&1)
    case "$out" in *"send private data"*) say "PASS $m: app data read then sent to the internet refused";; *) say "FAIL $m exfil: $out";; esac
    reset
    out=$("$S" $m --test-system $SYS -- sh -c "cd $USR && echo 1 > f && : > f && toybox truncate -s 0 f && cp /dev/null g && ln g l && echo 2 > h && mv -f h g && rm -rf $USR/* && cat $SYS/a >/dev/null && exit 4" 2>&1; echo "rc=$?")
    case "$out" in *"rc=4"*) echo "$out" | grep -q Blocked && say "FAIL $m temp folder: $out" || say "PASS $m: emptying, links, mv -f and rm -rf in /data/local/tmp all work";; *) say "FAIL $m temp folder rc: $out";; esac
done
# Closing the tab hangs up the sentinel: background jobs end with it, nohup ones are kept.
left() { ps -A -o ARGS | grep -c "^sleep $1"; }
"$S" --deadman -- sh -c 'sleep 401 & sleep 402 & nohup sleep 403 >/dev/null 2>&1 & wait' >/dev/null 2>&1 & sp=$!
sleep 1; kill -HUP $sp; sleep 2
j=$(( $(left 401) + $(left 402) )); n=$(left 403)
[ "$j" = 0 ] && [ "$n" = 1 ] && say "PASS hang-up (closing the tab) ends background jobs, nohup kept" || say "FAIL hang-up: $j jobs left, nohup $n"
pkill -f "^sleep 40[123]" 2>/dev/null; wait $sp 2>/dev/null
rm -rf $SYS $USR
