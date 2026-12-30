// LumenDo: how a controller's buttons and sticks become the built-in controls' own. No device access here, so the host
// test (src/test/cpp) runs it on any computer.
#ifndef LUMENDO_SEAT_MAP_H
#define LUMENDO_SEAT_MAP_H

#include <linux/input.h>
#include <stdbool.h>
#include <stddef.h>

#ifndef KEY_CNT
#define KEY_CNT (KEY_MAX + 1)
#endif
#ifndef ABS_CNT
#define ABS_CNT (ABS_MAX + 1)
#endif

#define LABEL_LEN 24
#define MAX_PADS 16
#define NINTENDO_VENDOR 0x057e
#define PLAYERS 4

// The controllers the seat makes for Players 2 to 4 are named this and their number.
#define PLAYER_NAME "LumenDo Player "

// An Android key layout (.kl): what each evdev code is to Android.
struct layout {
    char key[KEY_CNT][LABEL_LEN];
    char axis[ABS_CNT][LABEL_LEN];
};

// What a device can send.
struct caps {
    bool key[KEY_CNT];
    bool abs[ABS_CNT];
    int min[ABS_CNT];
    int max[ABS_CNT];
};

enum role { STICK_X, STICK_Y, RIGHT_X, RIGHT_Y, TRIGGER_L, TRIGGER_R, HAT_X, HAT_Y, ROLES };

// The seat: each source code's place on the built-in controls. -1: none.
struct seat {
    int key[KEY_CNT];
    int src_axis[ROLES];
    int dst_axis[ROLES];
    int src_trigger_key[2];
    int dst_trigger_key[2];
    int src_dpad[4]; // up, down, left, right
    // its triggers are only buttons, whatever axes it claims
    bool digital_triggers;
    // each trigger's axis has moved: until then the button pulls it
    bool trigger_moved[2];
    int src_ab[2];
    bool ab_swapped;
    struct caps src;
    struct caps dst;
};

// One event for the built-in controls.
struct out {
    int type;
    int code;
    int value;
};

struct pad_entry {
    char name[128];
    int vendor;
    int product;
    int version;
    int event; // the N of eventN, -1 for none
    bool gamepad;
};

void layout_parse(struct layout *into, const char *text);

// Entries of /proc/bus/input/devices; returns how many. The seat's own controllers are no gamepads to it.
int pads_parse(struct pad_entry *into, int max, const char *text);

// The built-in controls among [pads] (indexes), -1 when there are none. present[i]: its /dev node is there.
int pads_builtin(const struct pad_entry *pads, int count, const bool *present);

// The first other controller that is not in [skip], -1 for none.
int pads_external(const struct pad_entry *pads, int count, const bool *present, int builtin, const bool *skip);

// The entry whose ids name [index]'s key layout: AYN's firmware shows each controller again under its own ids.
int pads_real(const struct pad_entry *pads, int count, int index);

// The player (from 0) a new controller becomes: the first free one from [first] on, then the ones before it; -1 for none.
int player_free(const bool *taken, int first);

// [shown_layout] is the layout of the ids the device is read under (AYN's), for a controller whose axes the firmware moved.
// [nintendo]: B is the bottom button and A the right one, X the top one and Y the left one.
// False when the controller's main buttons and stick can't be placed: it is then left alone.
bool seat_build(struct seat *seat, const struct caps *src, const struct layout *src_layout, const struct layout *shown_layout,
                bool nintendo,
                const struct caps *dst, const struct layout *dst_layout);

// A and B change places, or go back.
void seat_swap_ab(struct seat *seat, bool on);

// Which of [lines] [name] is, from 0; -1 when none.
int names_find(const char *lines, const char *name);

// Line [n] (from 0) of [lines] into [name]; false when there is none or it is empty.
bool names_line(const char *lines, int n, char *name, size_t size);

// Whether [name] is one of [lines].
bool names_have(const char *lines, const char *name);

// What the built-in controls send for a source event, into [out] (room for 4); returns how many.
int seat_event(struct seat *seat, int type, int code, int value, struct out *out);

// Everything at rest, into [out] (room for KEY_CNT + ROLES); returns how many.
int seat_release(const struct seat *seat, struct out *out);

#endif
