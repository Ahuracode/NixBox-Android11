#!/bin/bash
# What starts with the system and what never does: units.sh ROOT. Units that need a real kernel of their own are masked.
set -euo pipefail; D=$1/etc/systemd/system; mkdir -p "$D"/{graphical,multi-user,sockets}.target.wants "$1/etc/systemd/user"
rm -f "$D"/getty.target.wants/* "$D/autovt@.service"
for u in systemd-udevd.service systemd-udevd-{kernel,control,varlink}.socket systemd-udev-{trigger,settle}.service systemd-hwdb-update.service \
    systemd-{networkd,resolved,timesyncd,homed,oomd,nsresourced,mountfsd,machined,importd,portabled}.service systemd-{machined,importd,nsresourced,mountfsd}.socket \
    systemd-logind.service systemd-logind-varlink.socket getty.target console-getty.service {getty,serial-getty,container-getty,modprobe}@.service \
    {tmp,dev-hugepages,dev-mqueue,sys-fs-fuse-connections,sys-kernel-config,sys-kernel-debug,sys-kernel-tracing}.mount proc-sys-fs-binfmt_misc.{automount,mount} \
    systemd-{binfmt,modules-load,sysctl,random-seed,boot-random-seed,remount-fs,firstboot,repart,hibernate-clear,machine-id-commit,machine-tags,pstore,network-generator,sysext,confext}.service \
    systemd-{pcrmachine,pcrnvdone,pcrosseparator,pcrphase-sysinit,pcrphase,pcrproduct,tpm2-setup-early,tpm2-setup}.service kmod-static-nodes.service systemd-tmpfiles-setup-dev{,-early}.service \
    systemd-{bootctl,creds,cryptenroll,factory-reset,firstboot,mute-console,pcrextend,pcrlock,repart,storage-block,storage-fs,sysext,sysinstall,sysupdate,coredump}.socket dm-event.socket systemd-ask-password-{console,wall}.path \
    {dirmngr,gpg-agent,gpg-agent-browser,gpg-agent-extra,gpg-agent-ssh,keyboxd}@etc-pacman.d-gnupg.socket ldconfig.service systemd-journal-catalog-update.service systemd-update-done.service; do ln -sfn /dev/null "$D/$u"; done
# PulseAudio is started by our session, with our settings
for u in pulseaudio.{service,socket} systemd-{importd,machined,ptybrokerd,storage-fs}.socket; do ln -sfn /dev/null "$1/etc/systemd/user/$u"; done
ln -sfn /usr/lib/systemd/system/graphical.target "$D/default.target"
ln -sfn /usr/lib/systemd/system/sshd.service "$D/multi-user.target.wants/"
ln -sfn /usr/lib/systemd/system/user@.service "$D/multi-user.target.wants/user@1000.service"
ln -sfn /usr/lib/systemd/system/nixbox-session.service "$D/graphical.target.wants/"
