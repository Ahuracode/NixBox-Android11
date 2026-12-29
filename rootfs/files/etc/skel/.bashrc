[[ $- != *i* ]] && return
. /etc/profile.d/nixbox.sh
PS1='\[\e[1;32m\]\u@\h\[\e[0m\]:\[\e[1;34m\]\w\[\e[0m\]\$ '
alias ls='ls --color=auto' ll='ls -la' grep='grep --color=auto'
[ -e ~/.hushlogin ] || cat /etc/motd 2>/dev/null
