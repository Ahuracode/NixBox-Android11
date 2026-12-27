// What a program that opened /dev/video0 or 1 shares with the app: a memory file that starts with this, then the pictures.
#pragma once
#define NB_CAM_MAGIC 0x6d6163786f62696eul
#define NB_CAM_BUFS 8
#define NB_CAM_AT 16384         // where the first picture starts; each starts at a multiple of this
enum { NB_MINE, NB_QUEUED, NB_DONE };
struct nb_camera {
    unsigned long magic;
    unsigned cam, w, h, fourcc, line, size, step, count;
    volatile unsigned gen;       // counts STREAMON; served is the gen the app fills pictures for
    volatile unsigned streaming, served;
    volatile unsigned bell;      // futex: a picture is ready
    volatile unsigned pictures;
    volatile unsigned long beat; // when the program last asked, in ms: the camera goes off when it no longer does
    struct { volatile unsigned state, order, sequence; unsigned long us; } b[NB_CAM_BUFS];
    unsigned order;
};
