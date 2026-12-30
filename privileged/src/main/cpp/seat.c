// LumenDo: external controllers as Players 1 to 4. Holds each one for itself (EVIOCGRAB) and plays its input elsewhere, so
// every emulator keeps the settings it has for each player whatever controller is connected: Player 1's on the built-in
// controls' own device, the others' on controllers it makes (uinput).
//
// Started as root by LumenDo: seat <LumenDo's pid> <folder>. It runs while the folder's "on" file is there and LumenDo
// lives, and says who plays in its "state" file. Nothing on the device is changed: when it ends, however it ends, the
// kernel lets go of the controllers and takes the made ones away.
#include "seat_map.h"

#include <errno.h>
#include <fcntl.h>
#include <linux/uinput.h>
#include <poll.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/file.h>
#include <sys/ioctl.h>
#include <sys/resource.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>

#define TICK_MS 250
// a button held as its controller comes is waited for this long
#define HELD_WAIT_TICKS 12
#define WORD (8 * sizeof(unsigned long))

static char folder[256];
static char owner_start[64];
static int owner;
static int slot_of_stat = 22;

static struct out outs[KEY_CNT + ROLES];

static bool read_file(const char *path, char *into, size_t size) {
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return false;
    size_t at = 0;
    ssize_t got;
    while (at < size - 1 && (got = read(fd, into + at, size - 1 - at)) > 0) at += (size_t)got;
    into[at] = 0;
    close(fd);
    return true;
}

// When the owner started: a pid used again by another process is not the owner.
static bool start_time(int pid, char *into, size_t size) {
    char path[64], text[1024];
    snprintf(path, sizeof(path), "/proc/%d/stat", pid);
    if (!read_file(path, text, sizeof(text))) return false;
    char *at = strrchr(text, ')');
    if (!at) return false;
    // fields count from 1 and the name is the 2nd
    char *field = strtok(at + 1, " ");
    for (int i = 3; field && i < slot_of_stat; i++) field = strtok(NULL, " ");
    if (!field) return false;
    snprintf(into, size, "%s", field);
    return true;
}

static bool wanted(void) {
    char path[300], started[64];
    snprintf(path, sizeof(path), "%s/on", folder);
    if (access(path, F_OK)) return false;
    return start_time(owner, started, sizeof(started)) && !strcmp(started, owner_start);
}

static void say(const char *text) {
    static char last[2048] = "-";
    char path[300], temp[300];
    if (!strcmp(text, last)) return;
    snprintf(last, sizeof(last), "%s", text);
    snprintf(path, sizeof(path), "%s/state", folder);
    snprintf(temp, sizeof(temp), "%s/state.new", folder);
    int fd = open(temp, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC | O_NOFOLLOW, 0644);
    if (fd < 0) return;
    bool written = write(fd, text, strlen(text)) == (ssize_t)strlen(text);
    fchmod(fd, 0644);
    close(fd);
    if (written) rename(temp, path);
}

static bool bit(const unsigned long *bits, int n) {
    return bits[(size_t)n / WORD] >> ((size_t)n % WORD) & 1;
}

static void read_caps(int fd, struct caps *caps) {
    unsigned long keys[KEY_CNT / WORD + 1] = {0}, axes[ABS_CNT / WORD + 1] = {0};
    memset(caps, 0, sizeof(*caps));
    ioctl(fd, EVIOCGBIT(EV_KEY, sizeof(keys)), keys);
    ioctl(fd, EVIOCGBIT(EV_ABS, sizeof(axes)), axes);
    for (int i = 0; i < KEY_CNT; i++) caps->key[i] = bit(keys, i);
    for (int i = 0; i < ABS_CNT; i++) {
        struct input_absinfo info;
        if (!bit(axes, i) || ioctl(fd, EVIOCGABS(i), &info)) continue;
        caps->abs[i] = true;
        caps->min[i] = info.minimum;
        caps->max[i] = info.maximum;
    }
}

// Android's key layout for a controller, found as Android finds it.
static bool read_layout(const struct pad_entry *pad, struct layout *layout) {
    static const char *const ROOTS[] = {"/product", "/system_ext", "/odm", "/vendor", "/system"};
    static char text[65536];
    char names[3][64], path[256];
    snprintf(names[0], sizeof(names[0]), "Vendor_%04x_Product_%04x_Version_%04x", pad->vendor, pad->product, pad->version);
    snprintf(names[1], sizeof(names[1]), "Vendor_%04x_Product_%04x", pad->vendor, pad->product);
    snprintf(names[2], sizeof(names[2]), "Generic");
    for (int n = 0; n < 3; n++) {
        for (size_t r = 0; r < sizeof(ROOTS) / sizeof(ROOTS[0]); r++) {
            snprintf(path, sizeof(path), "%s/usr/keylayout/%s.kl", ROOTS[r], names[n]);
            if (!read_file(path, text, sizeof(text))) continue;
            layout_parse(layout, text);
            return true;
        }
    }
    return false;
}

// False when the device is gone.
static bool send(int fd, const struct out *out, int count) {
    struct input_event events[KEY_CNT + ROLES + 1];
    memset(events, 0, sizeof(events[0]) * (size_t)(count + 1));
    for (int i = 0; i < count; i++) {
        events[i].type = (unsigned short)out[i].type;
        events[i].code = (unsigned short)out[i].code;
        events[i].value = out[i].value;
    }
    events[count].type = EV_SYN;
    events[count].code = SYN_REPORT;
    return write(fd, events, sizeof(events[0]) * (size_t)(count + 1)) >= 0 || errno == EINTR || errno == EAGAIN;
}

static bool nothing_held(int fd) {
    unsigned long keys[KEY_CNT / WORD + 1] = {0};
    if (ioctl(fd, EVIOCGKEY(sizeof(keys)), keys) < 0) return true;
    for (size_t i = 0; i < sizeof(keys) / sizeof(keys[0]); i++) if (keys[i]) return false;
    return true;
}

// A controller playing, by player. Player 1 plays on the built-in controls, the others on controllers of the seat's own.
struct player {
    bool taken;
    int from;
    int event;
    char name[128];
    struct seat seat;
    bool dropped;
    int count;
    struct out out[4 * 64];
};

static struct player players[PLAYERS];
static int to[PLAYERS] = {-1, -1, -1, -1};
static int builtin_event = -1;
static struct caps dst;
static struct layout dst_layout;

// The controller as it is now, after the kernel dropped events.
static void resync(int index) {
    struct player *player = &players[index];
    unsigned long keys[KEY_CNT / WORD + 1] = {0};
    struct out out[4];
    send(to[index], outs, seat_release(&player->seat, outs));
    if (ioctl(player->from, EVIOCGKEY(sizeof(keys)), keys) >= 0) {
        for (int i = 0; i < KEY_CNT; i++) {
            if (!bit(keys, i)) continue;
            int count = seat_event(&player->seat, EV_KEY, i, 1, out);
            if (count) send(to[index], out, count);
        }
    }
    for (int i = 0; i < ABS_CNT; i++) {
        struct input_absinfo info;
        if (!player->seat.src.abs[i] || ioctl(player->from, EVIOCGABS(i), &info)) continue;
        int count = seat_event(&player->seat, EV_ABS, i, info.value, out);
        if (count) send(to[index], out, count);
    }
}

static void leave(int index) {
    if (!players[index].taken) return;
    send(to[index], outs, seat_release(&players[index].seat, outs));
    close(players[index].from);
    players[index].taken = false;
}

// Plays what [index]'s controller has sent; false when the player's own device is gone.
static bool play(int index) {
    struct player *player = &players[index];
    struct input_event in[64];
    ssize_t got = read(player->from, in, sizeof(in));
    if (got < 0 && (errno == EINTR || errno == EAGAIN)) return true;
    if (got < (ssize_t)sizeof(in[0])) {
        leave(index);
        return true;
    }
    for (int i = 0; i < (int)(got / (ssize_t)sizeof(in[0])); i++) {
        if (in[i].type == EV_SYN && in[i].code == SYN_DROPPED) {
            player->dropped = true;
            player->count = 0;
        } else if (in[i].type == EV_SYN && in[i].code == SYN_REPORT) {
            bool sent = true;
            if (player->dropped) resync(index);
            else if (player->count) sent = send(to[index], player->out, player->count);
            player->dropped = false;
            player->count = 0;
            if (!sent) return false;
        } else if (!player->dropped && player->count <= (int)(sizeof(player->out) / sizeof(player->out[0])) - 4) {
            player->count += seat_event(&player->seat, in[i].type, in[i].code, in[i].value, player->out + player->count);
        }
    }
    return true;
}

// A controller of the seat's own, like the built-in controls but for its name, so that emulators tell the players apart.
// It stays until the seat ends: one that sleeps or reconnects never changes the players' order.
static bool make_player(int index, const struct pad_entry *builtin) {
    if (to[index] >= 0) return true;
    int fd = open("/dev/uinput", O_WRONLY | O_NONBLOCK | O_CLOEXEC);
    if (fd < 0) return false;
    struct uinput_setup setup;
    memset(&setup, 0, sizeof(setup));
    setup.id.bustype = BUS_USB;
    // AYN's own ids: its firmware shows any other controller again under them and takes the first away
    setup.id.vendor = (unsigned short)builtin->vendor;
    setup.id.product = (unsigned short)builtin->product;
    setup.id.version = (unsigned short)builtin->version;
    snprintf(setup.name, sizeof(setup.name), PLAYER_NAME "%d", index + 1);
    bool made = !ioctl(fd, UI_SET_EVBIT, EV_KEY) && !ioctl(fd, UI_SET_EVBIT, EV_ABS);
    for (int i = 0; made && i < KEY_CNT; i++) {
        if (dst.key[i]) made = !ioctl(fd, UI_SET_KEYBIT, i);
    }
    for (int i = 0; made && i < ABS_CNT; i++) {
        struct uinput_abs_setup axis;
        memset(&axis, 0, sizeof(axis));
        if (!dst.abs[i] || ioctl(to[0], EVIOCGABS(i), &axis.absinfo)) continue;
        axis.code = (unsigned short)i;
        axis.absinfo.value = 0;
        made = !ioctl(fd, UI_ABS_SETUP, &axis);
    }
    made = made && !ioctl(fd, UI_DEV_SETUP, &setup) && !ioctl(fd, UI_DEV_CREATE);
    if (!made) {
        int why = errno;
        close(fd);
        errno = why;
        return false;
    }
    to[index] = fd;
    return true;
}

// Everything let go: the seat ends, or the built-in controls' device went (switched to another mode).
static void leave_all(void) {
    for (int i = 0; i < PLAYERS; i++) {
        leave(i);
        if (to[i] >= 0) close(to[i]);
        to[i] = -1;
    }
    builtin_event = -1;
}

enum taken { TAKEN, LATER, UNKNOWN, FAILED };

// Two controllers of one name are told apart by a number, as LumenDo does before the game.
static void name_apart(const char *name, char *into, size_t size) {
    snprintf(into, size, "%s", name);
    for (int n = 2; n <= PLAYERS; n++) {
        bool used = false;
        for (int p = 0; p < PLAYERS; p++) used |= players[p].taken && !strcmp(players[p].name, into);
        if (!used) return;
        snprintf(into, size, "%.120s (%d)", name, n);
    }
}

// Makes [pad] a player. LATER: a button is held, which would stay down for Android.
static enum taken take(const struct pad_entry *pads, int count, int pad, int builtin, int index, bool may_wait) {
    static struct caps src;
    static struct layout src_layout, shown_layout;
    struct player *player = &players[index];
    char path[64];
    snprintf(path, sizeof(path), "/dev/input/event%d", pads[pad].event);
    int from = open(path, O_RDONLY | O_NONBLOCK | O_CLOEXEC);
    if (from < 0) return FAILED;
    enum taken result = UNKNOWN;
    read_caps(from, &src);
    const struct pad_entry *real = &pads[pads_real(pads, count, pad)];
    if (!read_layout(real, &src_layout) || !read_layout(&pads[pad], &shown_layout) ||
        !seat_build(&player->seat, &src, &src_layout, &shown_layout, real->vendor == NINTENDO_VENDOR, &dst, &dst_layout)) goto refuse;
    if (may_wait && !nothing_held(from)) {
        result = LATER;
        goto refuse;
    }
    result = FAILED;
    if (!make_player(index, &pads[builtin]) || ioctl(from, EVIOCGRAB, 1)) goto refuse;
    player->taken = true;
    player->from = from;
    player->event = pads[pad].event;
    player->dropped = false;
    player->count = 0;
    char name[sizeof(player->name)];
    player->name[0] = 0;
    name_apart(pads[pad].name, name, sizeof(name));
    memcpy(player->name, name, sizeof(name));
    return TAKEN;
refuse:;
    int why = errno;
    close(from);
    errno = why;
    return result;
}

static bool open_builtin(const struct pad_entry *pad) {
    char path[64];
    snprintf(path, sizeof(path), "/dev/input/event%d", pad->event);
    to[0] = open(path, O_RDWR | O_CLOEXEC);
    if (to[0] < 0) return false;
    read_caps(to[0], &dst);
    builtin_event = pad->event;
    return read_layout(pad, &dst_layout);
}

// The player new controllers start from, as the "on" file says: 2 leaves the built-in controls to Player 1 alone.
static int first_player(void) {
    char path[300], text[16];
    snprintf(path, sizeof(path), "%s/on", folder);
    return read_file(path, text, sizeof(text)) && text[0] == '2' ? 1 : 0;
}

// What is held is let go, and counts again once pressed anew: the press that asked for a change would otherwise come back
// from the new place and undo it.
static void let_go(int index) {
    if (players[index].taken) send(to[index], outs, seat_release(&players[index].seat, outs));
}

// LumenDo asks who each player is: the "place" file has a controller's name for each, or an empty line.
static void place_players(const struct pad_entry *builtin) {
    static struct player other;
    char path[300], text[1024], name[sizeof(other.name)];
    snprintf(path, sizeof(path), "%s/place", folder);
    if (!read_file(path, text, sizeof(text))) return;
    unlink(path);
    for (int a = 0; a < PLAYERS; a++) {
        if (!names_line(text, a, name, sizeof(name))) continue;
        int b = 0;
        while (b < PLAYERS && !(players[b].taken && !strcmp(players[b].name, name))) b++;
        if (b == PLAYERS || a == b) continue;
        if (!make_player(a, builtin) || (players[a].taken && !make_player(b, builtin))) return;
        let_go(a);
        let_go(b);
        other = players[a];
        players[a] = players[b];
        players[b] = other;
    }
}

// The next controller to seat: the first in the player's order ("order" file), then any other; -1 for none.
static int next_pad(const struct pad_entry *pads, int count, const bool *present, int builtin, const bool *skip) {
    static char order[4096];
    char path[300], name[128];
    bool passed[64];
    int best = -1, best_place = 0, pad;
    snprintf(path, sizeof(path), "%s/order", folder);
    if (!read_file(path, order, sizeof(order))) order[0] = 0;
    memcpy(passed, skip, sizeof(passed));
    while ((pad = pads_external(pads, count, present, builtin, passed)) >= 0) {
        passed[pad] = true;
        name_apart(pads[pad].name, name, sizeof(name));
        int place = names_find(order, name);
        if (place < 0) place = 4096;
        if (best >= 0 && place >= best_place) continue;
        best = pad;
        best_place = place;
    }
    return best;
}

// The controllers whose A and B the player wants swapped, by name: the "swap" file's lines.
static void swap_buttons(void) {
    static char text[4096];
    char path[300];
    snprintf(path, sizeof(path), "%s/swap", folder);
    if (!read_file(path, text, sizeof(text))) text[0] = 0;
    for (int p = 0; p < PLAYERS; p++) {
        if (!players[p].taken) continue;
        bool on = names_have(text, players[p].name);
        if (players[p].seat.ab_swapped == on) continue;
        let_go(p);
        seat_swap_ab(&players[p].seat, on);
    }
}

// Looks at which controllers there are, seats the new ones and says who plays.
static void look(void) {
    static char text[65536], state[2048];
    static struct pad_entry pads[64];
    // controllers that can't play, by event number: not tried again while they stay
    static bool refused[1024];
    static unsigned char waited[1024];
    bool present[64], skip[64], still[1024] = {false};
    const char *error = "";
    int count = read_file("/proc/bus/input/devices", text, sizeof(text)) ? pads_parse(pads, 64, text) : 0;
    for (int i = 0; i < count; i++) {
        char path[64];
        snprintf(path, sizeof(path), "/dev/input/event%d", pads[i].event);
        present[i] = pads[i].event >= 0 && pads[i].event < 1024 && !access(path, F_OK);
        skip[i] = false;
        if (!present[i]) continue;
        still[pads[i].event] = true;
        skip[i] = refused[pads[i].event];
        for (int p = 0; p < PLAYERS; p++) skip[i] |= players[p].taken && players[p].event == pads[i].event;
    }
    for (int i = 0; i < 1024; i++) {
        refused[i] = refused[i] && still[i];
        if (!still[i]) waited[i] = 0;
    }
    int builtin = pads_builtin(pads, count, present);
    if (builtin_event >= 0 && (builtin < 0 || pads[builtin].event != builtin_event)) leave_all();
    if (builtin < 0) {
        error = "no built-in controls";
    } else if (builtin_event < 0 && !open_builtin(&pads[builtin])) {
        error = strerror(errno);
        leave_all();
        builtin = -1;
    }
    if (builtin >= 0) place_players(&pads[builtin]);
    int pad;
    while (builtin >= 0 && (pad = next_pad(pads, count, present, builtin, skip)) >= 0) {
        int event = pads[pad].event;
        bool taken[PLAYERS];
        for (int p = 0; p < PLAYERS; p++) taken[p] = players[p].taken;
        int index = player_free(taken, first_player());
        if (index < 0) break;
        skip[pad] = true;
        enum taken result = take(pads, count, pad, builtin, index, waited[event] < HELD_WAIT_TICKS);
        if (result == LATER) {
            // the ones after it in the order wait too
            waited[event]++;
            break;
        }
        if (result == FAILED) error = strerror(errno);
        if (result == UNKNOWN) refused[event] = true;
    }
    swap_buttons();
    int at = snprintf(state, sizeof(state), "error\t%s\n", error);
    for (int p = 0; p < PLAYERS; p++) {
        if (players[p].taken) at += snprintf(state + at, sizeof(state) - (size_t)at, "player\t%d\t%s\n", p + 1, players[p].name);
    }
    for (int i = 0; i < count && at < (int)sizeof(state) - 160; i++) {
        if (present[i] && refused[pads[i].event]) at += snprintf(state + at, sizeof(state) - (size_t)at, "unknown\t%s\n", pads[i].name);
    }
    say(state);
}

static long long now_ms(void) {
    struct timespec now;
    clock_gettime(CLOCK_MONOTONIC, &now);
    return now.tv_sec * 1000LL + now.tv_nsec / 1000000;
}

static void run(void) {
    long long next = 0;
    for (;;) {
        // a stick that never rests keeps the wait from ever running out, so the time is asked for
        long long left = next - now_ms();
        if (left <= 0) {
            if (!wanted()) break;
            look();
            next = now_ms() + TICK_MS;
            left = TICK_MS;
        }
        struct pollfd waits[PLAYERS];
        for (int p = 0; p < PLAYERS; p++) {
            waits[p].fd = players[p].taken ? players[p].from : -1;
            waits[p].events = POLLIN;
            waits[p].revents = 0;
        }
        if (poll(waits, PLAYERS, (int)left) <= 0) continue;
        for (int p = 0; p < PLAYERS; p++) {
            if (waits[p].revents && !play(p)) {
                leave_all();
                break;
            }
        }
    }
    leave_all();
    say("");
}

int main(int argc, char **argv) {
    if (argc != 3 || (owner = atoi(argv[1])) <= 1 || strlen(argv[2]) >= sizeof(folder)) return 2;
    snprintf(folder, sizeof(folder), "%s", argv[2]);
    if (!start_time(owner, owner_start, sizeof(owner_start))) return 3;
    // one at a time; the lock goes with the process that holds it
    char path[300];
    snprintf(path, sizeof(path), "%s/lock", folder);
    int lock = open(path, O_RDWR | O_CREAT | O_CLOEXEC | O_NOFOLLOW, 0600);
    if (lock < 0) return 4;
    // LumenDo waits for one line of output: said before the work goes on by itself
    printf("ok\n");
    fflush(stdout);
    if (fork()) return 0;
    setsid();
    if (fork()) _exit(0);
    signal(SIGHUP, SIG_IGN);
    signal(SIGPIPE, SIG_IGN);
    int null = open("/dev/null", O_RDWR);
    for (int i = 0; i < 3 && null >= 0; i++) dup2(null, i);
    if (chdir("/")) return 5;
    // one that is just ending lets go within a tick
    for (int i = 0; flock(lock, LOCK_EX | LOCK_NB); i++) {
        if (i == 30) return 0;
        usleep(100 * 1000);
    }
    setpriority(PRIO_PROCESS, 0, -20);
    run();
    return 0;
}
