# In NixBox: CPU of each program (100 = one core) over SECS seconds, and memory.  ./tests/ssh.sh 'SECS=15 bash -l' < tests/load.sh
S=${SECS:-15}; s() { for p in /proc/[0-9]*; do r=$(cat $p/stat 2>/dev/null) || continue; set -- ${r##*) }; echo "${p#/proc/} $((${12} + ${13}))"; done; }
a=$(s); sleep $S; b=$(s); t=0; m=0
while read p c; do o=$(awk -v p=$p '$1==p{print $2}' <<<"$a"); d=$(((c - ${o:-0}) * 100 / S / 100)); rss=$(awk '/^Pss:/{print int($2/1024)}' /proc/$p/smaps_rollup 2>/dev/null)
  t=$((t + d)); m=$((m + ${rss:-0})); [ $d -ge 2 ] && printf '%4d%%  %5s MB  %s\n' $d "${rss:-?}" "$(tr '\0' ' ' < /proc/$p/cmdline | grep -oE '^[^ ]+|--type=[^ ]+|--utility-sub-type=[^ ]+' | tr '\n' ' ')"; done <<<"$b" | sort -rn
echo "memory: $(awk '/MemTotal/{t=$2}/MemAvailable/{a=$2}END{print int((t-a)/1024)" MB of "int(t/1024)" MB used on the whole phone"}' /proc/meminfo)"
