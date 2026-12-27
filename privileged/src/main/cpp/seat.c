// LumenDo: a controller in the built-in controls' seat. Holds an external controller for itself (EVIOCGRAB) and plays its
// input on the built-in controls' own device, so every emulator keeps the settings it has for them.
//
// Started as root by LumenDo: seat <LumenDo's pid> <folder>. It runs while the folder's "on" file is there and LumenDo
// lives, and says what it does in its "state" file. Nothing on the device is changed: when it ends, however it ends, the
// kernel lets go of the controller.
#include "seat_map.h"

#include <errno.h>
#include <fcntl.h>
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

#define TICK_MS 500
#define IDLE_WAIT_TICKS 6
#define WORD (8 * sizeof(unsigned long))

static char folder[256];
static char owner_start[64];
static int owner;
static int slot_of_stat = 22;

static struct seat seat;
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

static void say(const char *state, const char *detail) {
    static char last[256];
    char text[256], path[300], temp[300];
    snprintf(text, sizeof(text), "%s\t%s\n", state, detail);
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

// False when the built-in controls' device is gone (switched to another mode).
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

// The controller as it is now, after the kernel dropped events.
static void resync(int from, int to) {
    unsigned long keys[KEY_CNT / WORD + 1] = {0};
    struct out out[4];
    send(to, outs, seat_release(&seat, outs));
    if (ioctl(from, EVIOCGKEY(sizeof(keys)), keys) >= 0) {
        for (int i = 0; i < KEY_CNT; i++) {
            if (!bit(keys, i)) continue;
            int count = seat_event(&seat, EV_KEY, i, 1, out);
            if (count) send(to, out, count);
        }
    }
    for (int i = 0; i < ABS_CNT; i++) {
        struct input_absinfo info;
        if (!seat.src.abs[i] || ioctl(from, EVIOCGABS(i), &info)) continue;
        int count = seat_event(&seat, EV_ABS, i, info.value, out);
        if (count) send(to, out, count);
    }
}

// Plays [from] on [to] until it goes away or the seat is no longer wanted.
static void play(int from, int to) {
    struct input_event in[64];
    struct out out[4 * 64];
    int count = 0;
    bool dropped = false;
    for (;;) {
        struct pollfd wait = {.fd = from, .events = POLLIN};
        int ready = poll(&wait, 1, TICK_MS);
        if (ready < 0 && errno != EINTR) break;
        if (ready <= 0) {
            if (!wanted()) break;
            continue;
        }
        ssize_t got = read(from, in, sizeof(in));
        if (got < 0 && (errno == EINTR || errno == EAGAIN)) continue;
        if (got < (ssize_t)sizeof(in[0])) break;
        for (int i = 0; i < (int)(got / (ssize_t)sizeof(in[0])); i++) {
            if (in[i].type == EV_SYN && in[i].code == SYN_DROPPED) {
                dropped = true;
                count = 0;
            } else if (in[i].type == EV_SYN && in[i].code == SYN_REPORT) {
                if (dropped) resync(from, to);
                else if (count && !send(to, out, count)) return;
                dropped = false;
                count = 0;
            } else if (!dropped && count <= (int)(sizeof(out) / sizeof(out[0])) - 4) {
                count += seat_event(&seat, in[i].type, in[i].code, in[i].value, out + count);
            }
        }
        // a stick that never rests keeps the wait from ever running out
        static time_t checked;
        struct timespec now;
        clock_gettime(CLOCK_MONOTONIC, &now);
        if (now.tv_sec != checked) {
            checked = now.tv_sec;
            if (!wanted()) break;
        }
    }
    send(to, outs, seat_release(&seat, outs));
}

// Seats [pad]; false when it can't be, so it is left alone from now on.
static bool take(const struct pad_entry *pads, int count, int pad, int builtin) {
    static struct caps src, dst;
    static struct layout src_layout, dst_layout;
    char path[64];
    bool seated = false;
    snprintf(path, sizeof(path), "/dev/input/event%d", pads[pad].event);
    int from = open(path, O_RDONLY | O_CLOEXEC);
    snprintf(path, sizeof(path), "/dev/input/event%d", pads[builtin].event);
    int to = open(path, O_RDWR | O_CLOEXEC);
    if (from < 0 || to < 0) {
        say("error", strerror(errno));
        goto done;
    }
    read_caps(from, &src);
    read_caps(to, &dst);
    if (!read_layout(&pads[pads_real(pads, count, pad)], &src_layout) || !read_layout(&pads[builtin], &dst_layout) ||
        !seat_build(&seat, &src, &src_layout, &dst, &dst_layout)) {
        say("unknown", pads[pad].name);
        goto done;
    }
    // a button held as the controller is taken would stay down for Android
    for (int i = 0; i < IDLE_WAIT_TICKS * 10 && !nothing_held(from); i++) usleep(TICK_MS * 100);
    if (ioctl(from, EVIOCGRAB, 1)) {
        say("error", strerror(errno));
        goto done;
    }
    seated = true;
    say("seated", pads[pad].name);
    play(from, to);
done:
    if (from >= 0) close(from);
    if (to >= 0) close(to);
    return seated;
}

static void run(void) {
    static char text[65536];
    static struct pad_entry pads[64];
    // controllers that couldn't be seated, by event number: not tried again while they stay
    static bool refused[1024];
    while (wanted()) {
        bool present[64], skip[64];
        int count = read_file("/proc/bus/input/devices", text, sizeof(text)) ? pads_parse(pads, 64, text) : 0;
        bool still[1024] = {false};
        for (int i = 0; i < count; i++) {
            char path[64];
            snprintf(path, sizeof(path), "/dev/input/event%d", pads[i].event);
            present[i] = pads[i].event >= 0 && pads[i].event < 1024 && !access(path, F_OK);
            skip[i] = present[i] && refused[pads[i].event];
            if (skip[i]) still[pads[i].event] = true;
        }
        memcpy(refused, still, sizeof(refused));
        int builtin = pads_builtin(pads, count, present);
        int pad = builtin < 0 ? -1 : pads_external(pads, count, present, builtin, skip);
        if (pad >= 0) {
            if (!take(pads, count, pad, builtin)) refused[pads[pad].event] = true;
            usleep(100 * 1000);
            continue;
        }
        bool any_refused = false;
        for (int i = 0; i < count; i++) any_refused |= skip[i];
        if (builtin < 0) say("error", "no built-in controls");
        else if (!any_refused) say("waiting", "");
        usleep(TICK_MS * 1000);
    }
    say("off", "");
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
