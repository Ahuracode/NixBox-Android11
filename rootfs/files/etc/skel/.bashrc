[[ $- != *i* ]] && return
. /etc/profile.d/nixbox.sh
PS1='\[\e[32m\]\u@\h\[\e[0m\]:\[\e[34m\]\w\[\e[0m\]\$ '
alias ls='ls --color=auto' ll='ls -la'
cat <<'N'
NixBox: install programs without root, into your home directory
  pkg i NAME    install (or: pkg a)
  pkg f TEXT    find
  pkg rm NAME   remove
N
