# NixBox CLI: the environment of every login shell
export LANG=${LANG:-en_US.UTF-8} XDG_RUNTIME_DIR=/run/user/$(id -u) EDITOR=${EDITOR:-nano} PAGER=${PAGER:-less}
[ -n "$TERM" ] || export TERM=xterm-256color
# As on any Linux, programs may not raise their own priority (Android lets apps do it)
ulimit -e 20 2>/dev/null
# what pkg installed into ~/.local/pkg is found at its usual place; this is for programs that read the variables themselves
export XDG_DATA_DIRS=$HOME/.local/pkg/usr/share:/usr/local/share:/usr/share
