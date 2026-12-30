// Run on the build machine (fork-build.yml): cc -Isrc/main/cpp seat_map_test.c seat_map.c && ./a.out
#include "seat_map.h"

#include <stdio.h>
#include <string.h>

static int failures;
#define CHECK(what, ok) do { if (!(ok)) { failures++; printf("::error title=seat_map_test::%s (line %d)\n", what, __LINE__); } } while (0)

static const char GENERIC[] =
    "# comment\nkey 304   BUTTON_A\nkey 305 BUTTON_B\nkey 307 BUTTON_X\nkey 308 BUTTON_Y\nkey 310 BUTTON_L1\nkey 311 BUTTON_R1\n"
    "key 312 BUTTON_L2\nkey 313 BUTTON_R2\nkey 314 BUTTON_SELECT\nkey 315 BUTTON_START\nkey 316 BUTTON_MODE\nkey usage 0x0c0067 WINDOW\n"
    "axis 0x00 X\naxis 0x01 Y\naxis 0x02 Z\naxis 0x03 RX\naxis 0x04 RY\naxis 0x05 RZ\naxis 0x09 RTRIGGER\naxis 0x0a LTRIGGER\naxis 0x10 HAT_X\naxis 0x11 HAT_Y\n";
// a DualSense: north is Y, the triggers sit on Z / RZ
static const char SONY[] =
    "key 304 BUTTON_A\nkey 305 BUTTON_B\nkey 307 BUTTON_Y\nkey 308 BUTTON_X\nkey 312 BUTTON_L2\nkey 313 BUTTON_R2\n"
    "axis 0x00 X\naxis 0x01 Y\naxis 0x03 Z\naxis 0x04 RZ\naxis 0x02 LTRIGGER\naxis 0x05 RTRIGGER\naxis 0x10 HAT_X\naxis 0x11 HAT_Y\n";

// a Switch Pro Controller's own (Android's Vendor_057e_Product_2009.kl)
static const char NINTENDO[] =
    "key 0x130 BUTTON_A\nkey 0x131 BUTTON_B\nkey 0x133 BUTTON_Y\nkey 0x134 BUTTON_X\nkey 0x138 BUTTON_L2\nkey 0x139 BUTTON_R2\n"
    "axis 0x00 X\naxis 0x01 Y\naxis 0x03 Z\naxis 0x04 RZ\naxis 0x10 HAT_X\naxis 0x11 HAT_Y\n";

static void axis(struct caps *caps, int code, int min, int max) {
    caps->abs[code] = true;
    caps->min[code] = min;
    caps->max[code] = max;
}

static struct caps builtin(void) {
    struct caps caps;
    memset(&caps, 0, sizeof(caps));
    for (int i = 0x130; i <= 0x13e; i++) caps.key[i] = true;
    axis(&caps, ABS_X, -32768, 32767);
    axis(&caps, ABS_Y, -32768, 32767);
    axis(&caps, ABS_Z, -32768, 32767);
    axis(&caps, ABS_RZ, -32768, 32767);
    axis(&caps, ABS_GAS, 0, 1023);
    axis(&caps, ABS_BRAKE, 0, 1023);
    axis(&caps, ABS_HAT0X, -1, 1);
    axis(&caps, ABS_HAT0Y, -1, 1);
    return caps;
}

static struct seat seat;
static struct layout generic, sony, nintendo, none;
static struct out out[KEY_CNT + ROLES];

static void sony_pad(void) {
    struct caps pad, own = builtin();
    memset(&pad, 0, sizeof(pad));
    for (int i = 0x130; i <= 0x13e; i++) pad.key[i] = true;
    for (int i = 0; i <= ABS_RZ; i++) axis(&pad, i, 0, 255);
    axis(&pad, ABS_HAT0X, -1, 1);
    axis(&pad, ABS_HAT0Y, -1, 1);
    CHECK("a DualSense is seated", seat_build(&seat, &pad, &sony, &generic, false, &own, &generic));
    CHECK("its Y is the built-in Y", seat_event(&seat, EV_KEY, 307, 1, out) == 1 && out[0].code == 308 && out[0].value == 1);
    CHECK("its right stick is the built-in one", seat_event(&seat, EV_ABS, ABS_RX, 255, out) == 1 && out[0].code == ABS_Z && out[0].value == 32767);
    CHECK("a centred stick is centred", seat_event(&seat, EV_ABS, ABS_X, 128, out) == 1 && out[0].value > -200 && out[0].value < 200);
    CHECK("L2 is the left trigger", seat_event(&seat, EV_ABS, ABS_Z, 255, out) == 1 && out[0].code == ABS_BRAKE && out[0].value == 1023);
    CHECK("the button that comes with a moving trigger leaves its travel alone",
          seat_event(&seat, EV_KEY, BTN_TL2, 1, out) == 1 && out[0].code == BTN_TL2);
    CHECK("one that has not moved yet is pulled by its button", seat_event(&seat, EV_KEY, BTN_TR2, 1, out) == 2 && out[1].code == ABS_GAS);
    CHECK("out of range stays in it", seat_event(&seat, EV_ABS, ABS_X, 999, out) == 1 && out[0].value == 32767);
    CHECK("a key's repeat is the kernel's", seat_event(&seat, EV_KEY, 304, 2, out) == 0);
    int count = seat_release(&seat, out);
    bool held = false, tilted = false;
    for (int i = 0; i < count; i++) {
        if (out[i].type == EV_KEY) held |= out[i].value != 0;
        else tilted |= out[i].value != 0;
    }
    CHECK("let go, nothing stays down", count > ROLES && !held && !tilted);
}

static void xpad_usb(void) {
    // triggers on Z / RZ and right stick on RX / RY, with the generic layout and no L2 / R2 buttons; the D-pad as keys
    struct caps pad, own = builtin();
    memset(&pad, 0, sizeof(pad));
    for (int i = 0x130; i <= 0x13e; i++) pad.key[i] = i != BTN_TL2 && i != BTN_TR2;
    for (int i = 0; i < 4; i++) pad.key[BTN_DPAD_UP + i] = true;
    axis(&pad, ABS_X, -32768, 32767);
    axis(&pad, ABS_Y, -32768, 32767);
    axis(&pad, ABS_RX, -32768, 32767);
    axis(&pad, ABS_RY, -32768, 32767);
    axis(&pad, ABS_Z, 0, 255);
    axis(&pad, ABS_RZ, 0, 255);
    CHECK("an Xbox USB pad is seated", seat_build(&seat, &pad, &generic, &generic, false, &own, &generic));
    CHECK("RX is the right stick", seat_event(&seat, EV_ABS, ABS_RX, -32768, out) == 1 && out[0].code == ABS_Z && out[0].value == -32768);
    CHECK("RZ is the right trigger, button and all",
          seat_event(&seat, EV_ABS, ABS_RZ, 255, out) == 2 && out[0].code == ABS_GAS && out[0].value == 1023 && out[1].code == BTN_TR2 && out[1].value == 1);
    CHECK("D-pad keys move the hat", seat_event(&seat, EV_KEY, BTN_DPAD_RIGHT, 1, out) == 1 && out[0].code == ABS_HAT0X && out[0].value == 1);
    CHECK("and let it go", seat_event(&seat, EV_KEY, BTN_DPAD_RIGHT, 0, out) == 1 && out[0].value == 0);
    CHECK("Guide stays Guide", seat_event(&seat, EV_KEY, BTN_MODE, 1, out) == 1 && out[0].code == BTN_MODE);
}

static void digital_triggers(void) {
    struct caps pad, own = builtin();
    memset(&pad, 0, sizeof(pad));
    for (int i = 0x130; i <= 0x13e; i++) pad.key[i] = true;
    axis(&pad, ABS_X, 0, 255);
    axis(&pad, ABS_Y, 0, 255);
    axis(&pad, ABS_Z, 0, 255);
    axis(&pad, ABS_RZ, 0, 255);
    CHECK("a pad with button triggers is seated", seat_build(&seat, &pad, &generic, &generic, false, &own, &generic));
    CHECK("Z is the right stick", seat_event(&seat, EV_ABS, ABS_Z, 0, out) == 1 && out[0].code == ABS_Z && out[0].value == -32768);
    CHECK("its L2 pulls the trigger", seat_event(&seat, EV_KEY, BTN_TL2, 1, out) == 2 && out[1].code == ABS_BRAKE && out[1].value == 1023);
    CHECK("a pad whose buttons mean nothing is left alone", !seat_build(&seat, &pad, &none, &generic, false, &own, &generic));
}

static void switch_pro(void) {
    // as AYN's firmware shows it: the built-in controls' axes, though its own layout has the right stick on RX / RY
    struct caps pad = builtin(), own = builtin();
    CHECK("a Switch Pro Controller is seated", seat_build(&seat, &pad, &nintendo, &generic, true, &own, &generic));
    CHECK("its right stick plays",
          seat_event(&seat, EV_ABS, ABS_Z, 32767, out) == 1 && out[0].code == ABS_Z && out[0].value == 32767 &&
          seat_event(&seat, EV_ABS, ABS_RZ, -32768, out) == 1 && out[0].code == ABS_RZ && out[0].value == -32768);
    // the firmware sends A (right) on 304, B (bottom) on 305, Y (left) on 307 and X (top) on 308
    static const int places[4][2] = {{305, 304}, {304, 305}, {307, 307}, {308, 308}};
    for (int i = 0; i < 4; i++) {
        CHECK("its buttons play by place", seat_event(&seat, EV_KEY, places[i][0], 1, out) == 1 && out[0].code == places[i][1]);
    }
    seat_swap_ab(&seat, true);
    seat_swap_ab(&seat, true);
    CHECK("A and B swapped on request", seat_event(&seat, EV_KEY, 305, 1, out) == 1 && out[0].code == 305);
    CHECK("X and Y left alone", seat_event(&seat, EV_KEY, 308, 1, out) == 1 && out[0].code == 308);
    seat_swap_ab(&seat, false);
    CHECK("and back", seat_event(&seat, EV_KEY, 305, 1, out) == 1 && out[0].code == 304);
    CHECK("by its whole name", names_have("Pad\nPro Controller\n", "Pro Controller") && names_have("Pad", "Pad") &&
          !names_have("Pro Controller 2\n", "Pro Controller") && !names_have("", "Pad"));
    char line[8];
    CHECK("the order's places", names_find("Pad\nPro\n", "Pro") == 1 && names_find("Pad\nPro\n", "Pa") == -1);
    CHECK("a line each", names_line("\nPro\n", 1, line, sizeof(line)) && !strcmp(line, "Pro") && !names_line("\nPro\n", 0, line, sizeof(line)) &&
          !names_line("\nPro\n", 2, line, sizeof(line)) && !names_line("Too long a name", 0, line, sizeof(line)));
    CHECK("ZL is a button: it pulls the trigger",
          seat_event(&seat, EV_KEY, BTN_TL2, 1, out) == 2 && out[0].code == BTN_TL2 && out[1].code == ABS_BRAKE && out[1].value == 1023);
    CHECK("and lets it go", seat_event(&seat, EV_KEY, BTN_TL2, 0, out) == 2 && out[1].code == ABS_BRAKE && out[1].value == 0);
    CHECK("sent on the axis, as little as it may be, it is all the way too",
          seat_event(&seat, EV_ABS, ABS_GAS, 1, out) == 1 && out[0].code == ABS_GAS && out[0].value == 1023);
}

static void switch_pro_unmoved(void) {
    // with its own axes its layout says where each button is
    struct caps pad, own = builtin();
    memset(&pad, 0, sizeof(pad));
    for (int i = 0x130; i <= 0x13e; i++) pad.key[i] = true;
    axis(&pad, ABS_X, -32767, 32767);
    axis(&pad, ABS_Y, -32767, 32767);
    axis(&pad, ABS_RX, -32767, 32767);
    axis(&pad, ABS_RY, -32767, 32767);
    CHECK("as Linux shows it, it is seated too", seat_build(&seat, &pad, &nintendo, &generic, true, &own, &generic));
    CHECK("the bottom button is A", seat_event(&seat, EV_KEY, 304, 1, out) == 1 && out[0].code == 304);
    CHECK("the top one is Y", seat_event(&seat, EV_KEY, 307, 1, out) == 1 && out[0].code == 308);
}

static void players(void) {
    bool taken[PLAYERS] = {false};
    CHECK("the first is Player 1", player_free(taken, 0) == 0);
    CHECK("or Player 2, the built-in controls being Player 1", player_free(taken, 1) == 1);
    taken[1] = taken[2] = taken[3] = true;
    CHECK("the fourth then joins the built-in controls", player_free(taken, 1) == 0);
    taken[0] = true;
    CHECK("four are all", player_free(taken, 0) == -1);
}

#define PAD_BITS "B: KEY=7fff000000000000 0 0 0 0\nB: ABS=30627\n\n"
#define ENTRY(vendor, product, name, event) \
    "I: Bus=0005 Vendor=" vendor " Product=" product " Version=0113\nN: Name=\"" name "\"\nU: Uniq=\nH: Handlers=" event " cpufreq\n" PAD_BITS

static void devices(void) {
    struct pad_entry pads[MAX_PADS];
    bool all[MAX_PADS], skip[MAX_PADS] = {false};
    memset(all, true, sizeof(all));
    const char xbox[] =
        "I: Bus=0019 Vendor=0001 Product=0001 Version=0100\nN: Name=\"gpio-keys\"\nH: Handlers=event0\nB: KEY=c004000000000 0\n\n"
        ENTRY("2020", "0112", "Xbox Wireless Controller", "event7")
        ENTRY("045e", "0b13", "Xbox Wireless Controller", "event9")
        ENTRY("2020", "0111", "Xbox Wireless Controller", "event10");
    int count = pads_parse(pads, MAX_PADS, xbox);
    CHECK("four entries", count == 4 && !pads[0].gamepad && pads[1].gamepad && pads[1].event == 7);
    all[2] = false; // the firmware takes the real one's node away
    int own = pads_builtin(pads, count, all);
    CHECK("Xbox mode: the built-in controls", own == 1);
    int pad = pads_external(pads, count, all, own, skip);
    CHECK("the same-named controller is the external one", pad == 3 && pads_real(pads, count, pad) == 2);
    skip[3] = true;
    CHECK("a refused one is left", pads_external(pads, count, all, own, skip) == -1);
    skip[3] = false;
    all[2] = true;

    const char odin[] = ENTRY("054c", "0ce6", "DualSense", "event8") ENTRY("2020", "0111", "DualSense", "event9") ENTRY("2020", "0111", "Odin Controller", "event5");
    count = pads_parse(pads, MAX_PADS, odin);
    all[0] = false;
    own = pads_builtin(pads, count, all);
    CHECK("Odin mode: the one with no controller behind it", own == 2 && pads_external(pads, count, all, own, skip) == 1);
    count = pads_parse(pads, MAX_PADS, ENTRY("2020", "0111", "Odin Controller", "event5"));
    all[0] = true;
    CHECK("alone, nobody is external", pads_external(pads, count, all, pads_builtin(pads, count, all), skip) == -1);
    count = pads_parse(pads, MAX_PADS, ENTRY("2020", "0112", "Odin Controller", "event5") ENTRY("2020", "0112", "LumenDo Player 2", "event12"));
    CHECK("a controller the seat made is nobody's", count == 2 && !pads[1].gamepad && pads_external(pads, count, all, 0, skip) == -1);
    CHECK("no AYN controls, no seat", pads_builtin(pads, pads_parse(pads, MAX_PADS, ENTRY("045e", "0b13", "Pad", "event3")), all) == -1);
}

int main(void) {
    layout_parse(&generic, GENERIC);
    layout_parse(&sony, SONY);
    layout_parse(&nintendo, NINTENDO);
    layout_parse(&none, "");
    sony_pad();
    xpad_usb();
    digital_triggers();
    switch_pro();
    switch_pro_unmoved();
    players();
    devices();
    if (!failures) printf("seat map: all passed\n");
    return failures != 0;
}
