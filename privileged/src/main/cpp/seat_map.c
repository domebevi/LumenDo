#include "seat_map.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>

// AYN's own ids: the built-in controls in Xbox mode, and in Odin mode, which are also every other controller's stand-in.
#define AYN_VENDOR 0x2020
#define AYN_XBOX 0x0112
#define AYN_ODIN 0x0111

static void copy_label(char *to, const char *from) {
    // a label too long is none the seat knows
    if (strlen(from) < LABEL_LEN) strcpy(to, from);
}

void layout_parse(struct layout *into, const char *text) {
    memset(into, 0, sizeof(*into));
    char line[256];
    while (*text) {
        size_t len = strcspn(text, "\n");
        size_t take = len < sizeof(line) - 1 ? len : sizeof(line) - 1;
        memcpy(line, text, take);
        line[take] = 0;
        text += len + (text[len] == '\n');
        char kind[8], code_text[16], label[64];
        if (sscanf(line, " %7s %15s %63s", kind, code_text, label) != 3) continue;
        char *end;
        long code = strtol(code_text, &end, 0);
        // "key usage ..." names no evdev code
        if (*end || code < 0) continue;
        if (!strcmp(kind, "key") && code < KEY_CNT) copy_label(into->key[code], label);
        if (!strcmp(kind, "axis") && code < ABS_CNT) {
            // a split or inverted axis is no plain one
            if (strcmp(label, "split") && strcmp(label, "invert")) copy_label(into->axis[code], label);
        }
    }
}

// Whether [bit] is set in a /proc bitmap: hex words of 64 bits, the highest first.
static bool bitmap_has(const char *map, int bit) {
    unsigned long long words[32];
    int count = 0;
    while (count < 32) {
        char *end;
        unsigned long long word = strtoull(map, &end, 16);
        if (end == map) break;
        words[count++] = word;
        map = end;
    }
    int index = count - 1 - bit / 64;
    return index >= 0 && (words[index] >> (bit % 64) & 1);
}

int pads_parse(struct pad_entry *into, int max, const char *text) {
    int count = 0;
    char line[1024];
    struct pad_entry now;
    bool buttons = false, sticks = false, open = false;
    memset(&now, 0, sizeof(now));
    for (;;) {
        size_t len = strcspn(text, "\n");
        size_t take = len < sizeof(line) - 1 ? len : sizeof(line) - 1;
        memcpy(line, text, take);
        line[take] = 0;
        bool last = !text[len];
        text += len + !last;
        if (!strncmp(line, "I: ", 3)) {
            memset(&now, 0, sizeof(now));
            now.event = -1;
            buttons = sticks = false;
            open = sscanf(line, "I: Bus=%*x Vendor=%x Product=%x Version=%x", (unsigned *)&now.vendor, (unsigned *)&now.product, (unsigned *)&now.version) == 3;
        } else if (!strncmp(line, "N: Name=\"", 9)) {
            snprintf(now.name, sizeof(now.name), "%.*s", (int)strcspn(line + 9, "\""), line + 9);
        } else if (!strncmp(line, "H: Handlers=", 12)) {
            char *event = strstr(line, "event");
            if (event) now.event = atoi(event + 5);
        } else if (!strncmp(line, "B: KEY=", 7)) {
            buttons = bitmap_has(line + 7, BTN_GAMEPAD) || bitmap_has(line + 7, BTN_JOYSTICK);
        } else if (!strncmp(line, "B: ABS=", 7)) {
            sticks = bitmap_has(line + 7, ABS_X) && bitmap_has(line + 7, ABS_Y);
        }
        if ((!line[0] || last) && open) {
            now.gamepad = buttons && sticks && strncmp(now.name, PLAYER_NAME, strlen(PLAYER_NAME));
            if (count < max) into[count++] = now;
            open = false;
        }
        if (last) return count;
    }
}

int pads_real(const struct pad_entry *pads, int count, int index) {
    if (pads[index].vendor != AYN_VENDOR) return index;
    for (int i = 0; i < count; i++) {
        if (pads[i].gamepad && pads[i].vendor && pads[i].vendor != AYN_VENDOR && !strcasecmp(pads[i].name, pads[index].name)) return i;
    }
    return index;
}

int pads_builtin(const struct pad_entry *pads, int count, const bool *present) {
    for (int i = 0; i < count; i++) {
        if (pads[i].gamepad && present[i] && pads[i].vendor == AYN_VENDOR && pads[i].product == AYN_XBOX) return i;
    }
    for (int i = 0; i < count; i++) {
        if (pads[i].gamepad && present[i] && pads[i].vendor == AYN_VENDOR && pads[i].product == AYN_ODIN && pads_real(pads, count, i) == i) return i;
    }
    return -1;
}

int pads_external(const struct pad_entry *pads, int count, const bool *present, int builtin, const bool *skip) {
    for (int i = 0; i < count; i++) {
        if (i == builtin || skip[i] || !present[i] || !pads[i].gamepad) continue;
        // an AYN id with no controller behind it is the device's own, never an external one
        if (pads[i].vendor == AYN_VENDOR && pads_real(pads, count, i) == i) continue;
        return i;
    }
    return -1;
}

int player_free(const bool *taken, int first) {
    for (int i = 0; i < PLAYERS; i++) {
        int player = (first + i) % PLAYERS;
        if (!taken[player]) return player;
    }
    return -1;
}

static int find_key(const struct caps *caps, const struct layout *layout, const char *label) {
    for (int i = 0; i < KEY_CNT; i++) {
        if (caps->key[i] && !strcmp(layout->key[i], label)) return i;
    }
    return -1;
}

static int find_axis(const struct caps *caps, const struct layout *layout, const char *label) {
    for (int i = 0; i < ABS_CNT; i++) {
        if (caps->abs[i] && caps->max[i] > caps->min[i] && !strcmp(layout->axis[i], label)) return i;
    }
    return -1;
}

static int either(int first, int second) {
    return first >= 0 ? first : second;
}

// Which axis is which. Pads disagree on the right stick: Z / RZ, or RX / RY with the triggers on Z / RZ.
static void find_roles(const struct caps *caps, const struct layout *layout, int *axis) {
    axis[STICK_X] = find_axis(caps, layout, "X");
    axis[STICK_Y] = find_axis(caps, layout, "Y");
    axis[HAT_X] = find_axis(caps, layout, "HAT_X");
    axis[HAT_Y] = find_axis(caps, layout, "HAT_Y");
    int z = find_axis(caps, layout, "Z"), rz = find_axis(caps, layout, "RZ");
    int rx = find_axis(caps, layout, "RX"), ry = find_axis(caps, layout, "RY");
    axis[TRIGGER_L] = either(find_axis(caps, layout, "LTRIGGER"), find_axis(caps, layout, "BRAKE"));
    axis[TRIGGER_R] = either(find_axis(caps, layout, "RTRIGGER"), find_axis(caps, layout, "GAS"));
    bool on_r = rx >= 0 && ry >= 0;
    bool stick_on_z = z >= 0 && rz >= 0 && (!on_r || axis[TRIGGER_L] >= 0);
    axis[RIGHT_X] = stick_on_z ? z : rx;
    axis[RIGHT_Y] = stick_on_z ? rz : ry;
    if (!stick_on_z) {
        axis[TRIGGER_L] = either(axis[TRIGGER_L], z);
        axis[TRIGGER_R] = either(axis[TRIGGER_R], rz);
    }
}

static void swap(int *first, int *second) {
    int kept = *first;
    *first = *second;
    *second = kept;
}

bool seat_build(struct seat *seat, const struct caps *src, const struct layout *src_layout, const struct layout *shown_layout,
                bool nintendo,
                const struct caps *dst, const struct layout *dst_layout) {
    static const char *const DPAD[4] = {"DPAD_UP", "DPAD_DOWN", "DPAD_LEFT", "DPAD_RIGHT"};
    seat->src = *src;
    seat->dst = *dst;
    find_roles(src, src_layout, seat->src_axis);
    bool moved = false;
    // AYN's firmware sends a Switch Pro Controller's right stick on Z / RZ, not on the RX / RY of its own layout: where the
    // controller's layout finds no right stick, the axes are the firmware's, all of them
    if (seat->src_axis[RIGHT_X] < 0 || seat->src_axis[RIGHT_Y] < 0) {
        int shown[ROLES];
        find_roles(src, shown_layout, shown);
        moved = shown[RIGHT_X] >= 0 && shown[RIGHT_Y] >= 0;
        if (moved) memcpy(seat->src_axis, shown, sizeof(shown));
    }
    find_roles(dst, dst_layout, seat->dst_axis);
    // no Nintendo controller has triggers with a travel; AYN's firmware shows the axes all the same, and they stay still
    seat->digital_triggers = nintendo;
    seat->trigger_moved[0] = seat->trigger_moved[1] = false;
    for (int i = 0; i < KEY_CNT; i++) {
        seat->key[i] = src->key[i] && src_layout->key[i][0] ? find_key(dst, dst_layout, src_layout->key[i]) : -1;
    }
    int a = find_key(src, src_layout, "BUTTON_A"), b = find_key(src, src_layout, "BUTTON_B");
    int x = find_key(src, src_layout, "BUTTON_X"), y = find_key(src, src_layout, "BUTTON_Y");
    seat->src_ab[0] = a;
    seat->src_ab[1] = b;
    seat->ab_swapped = false;
    if (moved && nintendo) {
        // it sends a Nintendo controller's buttons by name as well (seen on an Odin 2 Portal: the bottom one came out as
        // B); the player wants them by place
        if (a >= 0 && b >= 0) swap(&seat->key[a], &seat->key[b]);
        if (x >= 0 && y >= 0) swap(&seat->key[x], &seat->key[y]);
    }
    for (int side = 0; side < 2; side++) {
        const char *label = side ? "BUTTON_R2" : "BUTTON_L2";
        seat->src_trigger_key[side] = find_key(src, src_layout, label);
        seat->dst_trigger_key[side] = find_key(dst, dst_layout, label);
    }
    for (int i = 0; i < 4; i++) {
        seat->src_dpad[i] = find_key(src, src_layout, DPAD[i]);
        // Linux's own D-pad codes, which Android's generic layout leaves out
        if (seat->src_dpad[i] < 0 && src->key[BTN_DPAD_UP + i]) seat->src_dpad[i] = BTN_DPAD_UP + i;
        // the built-in D-pad is an axis: the keys move it
        if (seat->src_dpad[i] >= 0 && seat->dst_axis[HAT_X] >= 0 && seat->dst_axis[HAT_Y] >= 0) seat->key[seat->src_dpad[i]] = -1;
    }
    return a >= 0 && b >= 0 && seat->key[a] >= 0 && seat->key[b] >= 0 && seat->src_axis[STICK_X] >= 0 && seat->dst_axis[STICK_X] >= 0 &&
           seat->src_axis[STICK_Y] >= 0 && seat->dst_axis[STICK_Y] >= 0;
}

void seat_swap_ab(struct seat *seat, bool on) {
    if (seat->ab_swapped == on) return;
    seat->ab_swapped = on;
    swap(&seat->key[seat->src_ab[0]], &seat->key[seat->src_ab[1]]);
}

int names_find(const char *lines, const char *name) {
    size_t size = strlen(name);
    for (int n = 0; *lines; n++) {
        size_t len = strcspn(lines, "\n");
        if (len == size && !memcmp(lines, name, len)) return n;
        lines += len + (lines[len] == '\n');
    }
    return -1;
}

bool names_line(const char *lines, int n, char *name, size_t size) {
    for (; n > 0 && *lines; n--) {
        size_t len = strcspn(lines, "\n");
        lines += len + (lines[len] == '\n');
    }
    size_t len = strcspn(lines, "\n");
    if (!len || len >= size) return false;
    memcpy(name, lines, len);
    name[len] = 0;
    return true;
}

bool names_have(const char *lines, const char *name) {
    return names_find(lines, name) >= 0;
}

static int put(struct out *out, int count, int type, int code, int value) {
    out[count].type = type;
    out[count].code = code;
    out[count].value = value;
    return count + 1;
}

static int scale(const struct seat *seat, int role, int value) {
    int from = seat->src_axis[role], to = seat->dst_axis[role];
    long long min = seat->src.min[from], range = (long long)seat->src.max[from] - min;
    long long out_min = seat->dst.min[to], out_range = (long long)seat->dst.max[to] - out_min;
    long long at = value - min;
    if (at < 0) at = 0;
    if (at > range) at = range;
    return (int)(out_min + (at * out_range + range / 2) / range);
}

static int rest(const struct seat *seat, int role) {
    int axis = seat->dst_axis[role];
    if (role == TRIGGER_L || role == TRIGGER_R) return seat->dst.min[axis];
    return (int)(((long long)seat->dst.min[axis] + seat->dst.max[axis] + 1) / 2);
}

int seat_event(struct seat *seat, int type, int code, int value, struct out *out) {
    int count = 0;
    if (type == EV_KEY) {
        // the kernel repeats keys by itself
        if (code < 0 || code >= KEY_CNT || value > 1) return 0;
        for (int i = 0; i < 4; i++) {
            int role = i < 2 ? HAT_Y : HAT_X;
            if (code != seat->src_dpad[i] || seat->key[code] >= 0 || seat->dst_axis[role] < 0) continue;
            int axis = seat->dst_axis[role];
            int pressed = i % 2 ? seat->dst.max[axis] : seat->dst.min[axis];
            return put(out, 0, EV_ABS, axis, value ? pressed : rest(seat, role));
        }
        if (seat->key[code] >= 0) count = put(out, count, EV_KEY, seat->key[code], value);
        for (int side = 0; side < 2; side++) {
            int role = side ? TRIGGER_R : TRIGGER_L;
            // a trigger that is only a button pulls the built-in one all the way
            bool button_only = seat->src_axis[role] < 0 || seat->digital_triggers || !seat->trigger_moved[side];
            if (code == seat->src_trigger_key[side] && button_only && seat->dst_axis[role] >= 0) {
                count = put(out, count, EV_ABS, seat->dst_axis[role], value ? seat->dst.max[seat->dst_axis[role]] : rest(seat, role));
            }
        }
        return count;
    }
    if (type != EV_ABS) return 0;
    for (int role = 0; role < ROLES; role++) {
        if (seat->src_axis[role] != code) continue;
        int side = role == TRIGGER_L ? 0 : role == TRIGGER_R ? 1 : -1;
        if (side >= 0) {
            if (value > seat->src.min[code]) seat->trigger_moved[side] = true;
            if (seat->digital_triggers) value = value > seat->src.min[code] ? seat->src.max[code] : seat->src.min[code];
        }
        if (seat->dst_axis[role] >= 0) count = put(out, count, EV_ABS, seat->dst_axis[role], scale(seat, role, value));
        // one that is only an axis presses the built-in button too, half way down
        if (side >= 0 && seat->src_trigger_key[side] < 0 && seat->dst_trigger_key[side] >= 0) {
            long long half = ((long long)seat->src.min[code] + seat->src.max[code]) / 2;
            count = put(out, count, EV_KEY, seat->dst_trigger_key[side], value > half);
        }
        return count;
    }
    return 0;
}

int seat_release(const struct seat *seat, struct out *out) {
    int count = 0;
    bool done[KEY_CNT] = {false};
    for (int i = 0; i < KEY_CNT; i++) {
        int key = seat->key[i];
        if (key >= 0 && !done[key]) {
            done[key] = true;
            count = put(out, count, EV_KEY, key, 0);
        }
    }
    for (int side = 0; side < 2; side++) {
        int key = seat->dst_trigger_key[side];
        if (key >= 0 && !done[key]) count = put(out, count, EV_KEY, key, 0);
    }
    for (int role = 0; role < ROLES; role++) {
        if (seat->dst_axis[role] >= 0) count = put(out, count, EV_ABS, seat->dst_axis[role], rest(seat, role));
    }
    return count;
}
