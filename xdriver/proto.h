// What the app and the X driver say to each other over the socket /run/nixbox/display (the app listens).
#pragma once
#include <stdint.h>
struct nb_msg { uint32_t type; int32_t a, b, c, d, e; int64_t t; };
enum {
    // app to X
    NB_SCREEN = 1,   // a x b pixels, c bytes a line, d buffers (their dma-buf fds come along), e refresh in mHz
    NB_TOUCH,        // a 0 down 1 move 2 up, b finger, c d position in pixels
    NB_MOVE,         // pointer to a b in pixels
    NB_REL,          // pointer by a b
    NB_BUTTON,       // a button (1 left 2 middle 3 right), b down
    NB_SCROLL,       // a across, b down, in 1/120 of a notch
    NB_KEY,          // a Linux key code, b down
    NB_FREE,         // buffer a left the screen and can be drawn to
    // X to app
    NB_SHOW = 32,    // show buffer a; b c d e is what changed: x y w h
};
