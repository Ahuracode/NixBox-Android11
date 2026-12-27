#!/bin/bash
# How long a sound takes from a program through the speaker and the microphone back to a program: tests/ssh.sh 'bash -l' < tests/delay.sh
awk 'BEGIN{for(i=0;i<48000*0.4;i++){v=int(12000*sin(6.2831853*1000*i/48000));if(v<0)v+=65536;printf "\\x%02x\\x%02x",v%256,int(v/256)}}' > /tmp/t.hex; printf "$(cat /tmp/t.hex)" > /tmp/t.raw
timeout 9 parecord --raw --format=s16le --rate=48000 --channels=1 --latency-msec=20 /tmp/m.raw & sleep 2
for i in 1 2 3; do stat -c %s /tmp/m.raw; paplay --raw --format=s16le --rate=48000 --channels=1 --latency-msec=20 /tmp/t.raw; sleep 1.4; done > /tmp/at.txt; wait
# the tone is there when 1 kHz holds most of the sound's energy for 100 ms on end
od -An -td2 -v -w960 /tmp/m.raw | awk 'NR==FNR{at[++n]=$1/2;next}{a=b=e=0;for(i=1;i<=NF;i++){s=$i+1.98288972*a-b;b=a;a=s;e+=$i*$i}q=a*a+b*b-1.98288972*a*b;f=e>0?2*q/(NF*e):0;r++
if(f>0.6&&sqrt(q)/240>30){if(++run==10&&r-end>50){k++;t[k]=(r-10)*480}if(run>=10)end=r}else run=0}
END{printf "recorded %d ms, %d tones\n",r*10,k;for(i=1;i<=k;i++)printf "tone %d at %d ms, played at %d ms: %d ms\n",i,t[i]/48,at[i]/48,(t[i]-at[i])/48}' /tmp/at.txt -
rm -f /tmp/m.raw /tmp/t.raw /tmp/t.hex /tmp/at.txt
