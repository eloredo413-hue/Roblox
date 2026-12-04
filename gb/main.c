// BrickPlay GB: a Game Boy (DMG) demake of BrickPlay, dressed as a 1988 home computer game: it "loads from a floppy",
// then you choose one of four maps from a grid of numbered pictures next to a big blocky avatar. Four stages of studded bricks, kill bricks (lava), trusses,
// springs and spawn-pad checkpoints, played by a blocky figure with the 2007-style arm and leg swing and 2006-style
// physics (a jump mostly keeps the speed it started with, a little bounce on landing). It breaks apart when it dies.
// Build: see build_gb.sh (GBDK-2020).
#include <gb/gb.h>
#include <stdint.h>
#include "assets.h"

#define FONT_BASE 32          // font tiles are loaded at their ASCII codes (32..95)
#define SUB 16                // positions are in 1/16 pixel
#define PW 10                 // player box, pixels
#define PH 22
#define GRAVITY 4             // 0.25 px/frame^2
#define JUMP_V 68             // 4.25 px/frame
#define SPRING_V 108          // 6.75 px/frame
#define MAX_FALL 80           // 5 px/frame (less than a tile, so it can't pass through one)
#define WALK_V 22             // 1.375 px/frame
#define CLIMB_V 14

// ------------------------------------------------------------------ state
static uint8_t stage;
static const uint8_t *map;
static int16_t px, py, vx, vy;           // player box top-left, 1/16 px
static uint8_t grounded, climbing, facing_left, dead, air_frames;
static int16_t spawn_x, spawn_y;
static uint16_t cam_x;                    // pixels
static uint8_t frame_count, lava_frame;
static uint16_t deaths, ticks, seconds;
static uint8_t jump_held, land_timer, jump_lock;
static uint8_t jump_cut_ok;               // the rise came from a jump (letting go of A early makes it lower)
static uint8_t fall_snd;                  // the falling whoosh is playing
static uint8_t arm_level;                 // 0 down .. 3 straight up: the arms come down slowly after a jump
static uint8_t arm_timer;
static uint8_t walk_phase;
static uint8_t dead_timer;
static int16_t deb_x[4], deb_y[4], deb_vx[4], deb_vy[4];
static uint8_t col_slot[32];              // which map column is in each of the 32 background map columns
static uint8_t col_buf[MAP_H];
static uint8_t text_buf[20];
static uint8_t cleared[STAGE_COUNT];      // maps finished this session (a tick on the map select)
static uint8_t selected;

static uint8_t tile_at(int16_t tx, int16_t ty) {
    if (tx < 0 || tx >= MAP_W) return T_BRICK;     // walls at the ends of the stage
    if (ty < 0 || ty >= MAP_H) return T_SKY;
    return map[(uint16_t)ty * MAP_W + tx];
}

static uint8_t solid(uint8_t t) {
    return t == T_BRICK_TOP || t == T_BRICK || t == T_SPRING || t == T_PAD || t == T_PAD_ON;
}

// ------------------------------------------------------------------ sound (the DMG's own channels)
static void sound_init(void) {
    NR52_REG = 0x80;
    NR50_REG = 0x77;
    NR51_REG = 0xFF;
}

static void sfx_jump(void) {           // a short click, like pressing a plastic button
    NR10_REG = 0x00; NR11_REG = 0x81; NR12_REG = 0x71; NR13_REG = 0xC0; NR14_REG = 0x87;
}

static void sfx_fall(void) {           // a whoosh of air, until landing
    if (fall_snd) return;
    fall_snd = 1;
    NR41_REG = 0x00; NR42_REG = 0x2D; NR43_REG = 0x34; NR44_REG = 0x80;
}

static void sfx_land(void) {
    if (!fall_snd) return;
    fall_snd = 0;
    NR42_REG = 0x00; NR44_REG = 0x80;      // stop the whoosh
}

static void sfx_die(void) {            // a falling "oof"
    NR10_REG = 0x2F; NR11_REG = 0x80; NR12_REG = 0xF3; NR13_REG = 0x00; NR14_REG = 0x86;
    NR41_REG = 0x00; NR42_REG = 0xA2; NR43_REG = 0x55; NR44_REG = 0x80;
}

static void sfx_spring(void) {         // boing: a rising sweep
    NR10_REG = 0x17; NR11_REG = 0x80; NR12_REG = 0xF2; NR13_REG = 0x00; NR14_REG = 0x85;
}

static void sfx_ding(uint8_t hi) {     // checkpoint / menu
    NR21_REG = 0x80; NR22_REG = 0xC3; NR23_REG = hi ? 0xD6 : 0x9D; NR24_REG = 0x87;
}

// ------------------------------------------------------------------ text
static void put_text(uint8_t x, uint8_t y, const char *s) {
    uint8_t n = 0;
    while (s[n] && n < 20) { text_buf[n] = (uint8_t)s[n]; n++; }
    if (n) set_bkg_tiles(x, y, n, 1, text_buf);
}

static void win_text(uint8_t x, const char *s) {
    uint8_t n = 0;
    while (s[n] && n < 20) { text_buf[n] = (uint8_t)s[n]; n++; }
    if (n) set_win_tiles(x, 0, n, 1, text_buf);
}

static void num_text(char *out, uint16_t v, uint8_t digits) {
    out[digits] = 0;
    while (digits) { digits--; out[digits] = '0' + (v % 10); v /= 10; }
}

static void clear_bkg(void) {
    uint8_t row[32], i;
    for (i = 0; i < 32; i++) row[i] = T_SKY;
    for (i = 0; i < 32; i++) set_bkg_tiles(0, i, 32, 1, row);
}

static void hud(void) {
    char n[6];
    win_text(0, "MAP     OOF    T    ");
    n[0] = '1' + stage; n[1] = 0;
    win_text(4, n);
    num_text(n, deaths, 3); win_text(11, n);
    num_text(n, seconds, 3); win_text(16, n);
}

// ------------------------------------------------------------------ background streaming
static void load_column(uint8_t c) {
    uint8_t y;
    for (y = 0; y < MAP_H; y++) col_buf[y] = map[(uint16_t)y * MAP_W + c];
    set_bkg_tiles(c & 31, 0, 1, MAP_H, col_buf);
    col_slot[c & 31] = c;
}

static void stream_columns(void) {
    int16_t first = (int16_t)(cam_x >> 3) - 1, c;
    for (c = first; c <= first + 22; c++) {
        if (c < 0 || c >= MAP_W) continue;
        if (col_slot[c & 31] != (uint8_t)c) load_column((uint8_t)c);
    }
}

static void set_map_tile(uint8_t tx, uint8_t ty, uint8_t t) {
    // the map is in ROM, so a changed tile (a lit checkpoint) is only drawn; it acts the same
    if (col_slot[tx & 31] == tx) set_bkg_tile_xy(tx & 31, ty, t);
}

// ------------------------------------------------------------------ player
static uint8_t box_hits_solid(int16_t x, int16_t y) {
    int16_t x0 = (x >> 4) >> 3, x1 = ((x >> 4) + PW - 1) >> 3;
    int16_t y0 = (y >> 4) >> 3, y1 = ((y >> 4) + PH - 1) >> 3, tx, ty;
    for (ty = y0; ty <= y1; ty++)
        for (tx = x0; tx <= x1; tx++)
            if (solid(tile_at(tx, ty))) return 1;
    return 0;
}

static uint8_t box_touches(uint8_t t1, uint8_t t2, uint8_t inset) {
    int16_t x0 = ((px >> 4) + inset) >> 3, x1 = ((px >> 4) + PW - 1 - inset) >> 3;
    int16_t y0 = ((py >> 4) + inset) >> 3, y1 = ((py >> 4) + PH - 1 - inset) >> 3, tx, ty;
    uint8_t t;
    for (ty = y0; ty <= y1; ty++)
        for (tx = x0; tx <= x1; tx++) {
            t = tile_at(tx, ty);
            if (t == t1 || t == t2) return 1;
        }
    return 0;
}

static void spawn(void) {
    px = spawn_x; py = spawn_y; vx = vy = 0;
    grounded = 0; climbing = 0; dead = 0; air_frames = 0; jump_lock = 0; jump_cut_ok = 0;
    arm_level = 0; land_timer = 0;
}

static void die(void) {
    uint8_t i;
    if (dead) return;
    dead = 1;
    dead_timer = 0;
    deaths++;
    fall_snd = 1;
    sfx_land();
    sfx_die();
    // the figure breaks into its pieces: head, torso, arm, leg
    for (i = 0; i < 4; i++) {
        deb_x[i] = px + (int16_t)(i & 1) * (6 * SUB);
        deb_y[i] = py + (int16_t)i * (5 * SUB);
        deb_vx[i] = (i & 1) ? 18 + i * 4 : -18 - i * 4;
        deb_vy[i] = -40 - (int16_t)(3 - i) * 12;
    }
}

static void move_player(uint8_t keys) {
    int16_t target, accel, nx, ny;
    uint8_t below, t;
    int16_t fx, fy;

    // walking: quick on the ground; in the air the jump mostly keeps its speed (the 2006 glide)
    target = 0;
    if (keys & J_LEFT) target = -WALK_V;
    if (keys & J_RIGHT) target = WALK_V;
    accel = grounded || climbing ? 4 : 1;
    if (vx < target) { vx += accel; if (vx > target) vx = target; }
    else if (vx > target) { vx -= accel; if (vx < target) vx = target; }
    if (grounded || climbing) {
        if (keys & J_LEFT) facing_left = 1;
        if (keys & J_RIGHT) facing_left = 0;
    }

    // trusses: hold up or down on one to climb; climbing off the top gives a little hop onto the ledge
    if (box_touches(T_TRUSS, T_TRUSS, 2)) {
        if (keys & (J_UP | J_DOWN)) climbing = 1;
    } else {
        if (climbing && (keys & J_UP)) { vy = -40; vx = target; jump_cut_ok = 0; }
        climbing = 0;
    }

    if (climbing) {
        vy = (keys & J_UP) ? -CLIMB_V : (keys & J_DOWN) ? CLIMB_V : 0;
        if ((keys & J_A) && !jump_held) { climbing = 0; vy = -JUMP_V; jump_cut_ok = 1; sfx_jump(); sfx_fall(); arm_level = 3; }
    } else {
        // jumping (not straight after a landing: the old physics' little pause)
        if (jump_lock) jump_lock--;
        if ((keys & J_A) && !jump_held && grounded && !jump_lock) {
            vy = -JUMP_V;
            grounded = 0;
            jump_cut_ok = 1;
            arm_level = 3;
            sfx_jump();
            sfx_fall();
        }
        vy += GRAVITY;
        if (vy > MAX_FALL) vy = MAX_FALL;
        // let go of A early for a lower jump
        if (jump_cut_ok && !(keys & J_A) && vy < -24) vy = -24;
        if (vy >= 0) jump_cut_ok = 0;
    }
    jump_held = (keys & J_A) ? 1 : 0;

    // move and collide, one axis at a time
    nx = px + vx;
    if (box_hits_solid(nx, py)) {
        if (vx > 0) nx = ((((nx >> 4) + PW) >> 3) << 3) * SUB - PW * SUB;
        else nx = ((((nx >> 4) >> 3) + 1) << 3) * SUB;
        vx = 0;
    }
    px = nx;
    ny = py + vy;
    below = 0;
    if (box_hits_solid(px, ny)) {
        if (vy > 0) {
            ny = ((((ny >> 4) + PH) >> 3) << 3) * SUB - PH * SUB;
            below = 1;
        } else ny = ((((ny >> 4) >> 3) + 1) << 3) * SUB;
        if (vy > 0 && !grounded) {
            // landed: a spring throws you up, a checkpoint saves your place, a long fall gives a little bounce
            fx = ((px >> 4) + PW / 2) >> 3;
            fy = (((ny >> 4) + PH) >> 3);
            t = tile_at(fx, fy);
            sfx_land();
            if (t == T_SPRING) {
                vy = -SPRING_V;
                below = 0;
                jump_cut_ok = 0;
                arm_level = 3;
                sfx_spring();
            } else {
                if (vy > 40) { land_timer = 6; jump_lock = 8; }
                if (t == T_PAD || t == T_PAD_ON) {
                    int16_t sx = (int16_t)fx * 8 * SUB - 1 * SUB, sy = ((int16_t)fy * 8 - PH) * SUB;
                    if (sx != spawn_x || sy != spawn_y) {
                        spawn_x = sx; spawn_y = sy;
                        set_map_tile((uint8_t)fx, (uint8_t)fy, T_PAD_ON);
                        sfx_ding(1);
                    }
                }
                vy = 0;
            }
        } else vy = 0;
    }
    py = ny;
    if (!below && !climbing) {
        // still on the ground if a solid tile is right under the feet
        if (vy >= 0 && box_hits_solid(px, py + SUB)) below = 1;
    }
    if (below && !grounded) air_frames = 0;
    grounded = below;
    if (!grounded && !climbing) air_frames++;
    if (!grounded && !climbing && air_frames == 10) sfx_fall();     // walked off an edge
    if (climbing) sfx_land();

    // kill bricks, falling off the world, the goal
    if (box_touches(T_LAVA_TOP, T_LAVA, 2)) die();
    if ((py >> 4) > MAP_H * 8 + 8) die();
}

// the 2007-style animation: legs and arms swing while walking, both arms straight up in the air (and climbing,
// as it looked with the 2006 physics), coming down slowly after landing
static uint8_t pose_frame(void) {
    static const uint8_t run_cycle[8] = { 1, 2, 0, 3, 4, 3, 0, 2 };
    if (!grounded || climbing) { arm_level = 3; arm_timer = 0; return 5; }
    if (arm_level) {
        if (++arm_timer >= 6) { arm_timer = 0; arm_level--; }
        return arm_level == 3 ? 5 : arm_level == 2 ? 6 : arm_level == 1 ? 7 : 0;
    }
    if (vx > 6 || vx < -6) {
        walk_phase += (vx > 0 ? vx : -vx) >> 2;
        return run_cycle[(walk_phase >> 4) & 7];
    }
    return 0;
}

static void draw_player(void) {
    uint8_t f = pose_frame(), i, r, c, tile;
    int16_t sx = (px >> 4) - 3 - (int16_t)cam_x, sy = (py >> 4) - 2 + (land_timer ? 1 : 0);
    if (land_timer) land_timer--;
    for (r = 0; r < 3; r++)
        for (c = 0; c < 2; c++) {
            i = r * 2 + c;
            tile = f * 6 + r * 2 + (facing_left ? 1 - c : c);
            set_sprite_tile(i, tile);
            set_sprite_prop(i, facing_left ? S_FLIPX : 0);
            if (sx + c * 8 < -8 || sx + c * 8 > 168) hide_sprite(i);
            else move_sprite(i, (uint8_t)(sx + c * 8 + 8), (uint8_t)(sy + r * 8 + 16));
        }
    for (i = 6; i < 10; i++) hide_sprite(i);
}

static void draw_debris(void) {
    uint8_t i;
    int16_t sx, sy;
    for (i = 0; i < 6; i++) hide_sprite(i);
    for (i = 0; i < 4; i++) {
        deb_vy[i] += GRAVITY;
        deb_x[i] += deb_vx[i];
        deb_y[i] += deb_vy[i];
        sx = (deb_x[i] >> 4) - (int16_t)cam_x;
        sy = deb_y[i] >> 4;
        set_sprite_tile(6 + i, SPR_DEBRIS + i);
        set_sprite_prop(6 + i, 0);
        if (sx < -8 || sx > 168 || sy < -16 || sy > 150) hide_sprite(6 + i);
        else move_sprite(6 + i, (uint8_t)(sx + 8), (uint8_t)(sy + 16));
    }
}

static void update_camera(void) {
    int16_t target = (px >> 4) + PW / 2 - 80;
    int16_t max = MAP_W * 8 - 160;
    if (target < 0) target = 0;
    if (target > max) target = max;
    cam_x = (uint16_t)target;
    stream_columns();
    move_bkg((uint8_t)cam_x, 0);
}

// ------------------------------------------------------------------ screens
static void wait_start(void) {
    while (joypad() & (J_START | J_A)) vsync();
    while (!(joypad() & (J_START | J_A))) { vsync(); frame_count++; }
    sfx_ding(0);
}

static void title_screen(void) {
    // BRICK / PLAY spelled with studded bricks
    static const char *big[] = {
        "### ###  #  ## #  #",
        "# # # #  # #   # # ",
        "##  ##   # #   ##  ",
        "# # # #  # #   # # ",
        "### # #  #  ## #  #",
        "",
        "  ###  #     #  # #",
        "  # #  #    # # # #",
        "  ###  #    ###  # ",
        "  #    #    # #  # ",
        "  #    ###  # #  # ",
    };
    uint8_t x, y, row[20];
    HIDE_WIN;
    move_bkg(0, 0);
    clear_bkg();
    for (y = 0; y < 11; y++) {
        const char *s = big[y];
        for (x = 0; x < 20; x++) row[x] = T_SKY;
        for (x = 0; s[x] && x < 20; x++)
            if (s[x] == '#') {
                uint8_t above = 0, k;
                if (y > 0) {
                    const char *u = big[y - 1];
                    for (k = 0; u[k] && k < x; k++) ;
                    above = (k == x && u[x] == '#');
                }
                row[x] = above ? T_BRICK : T_BRICK_TOP;
            }
        set_bkg_tiles(0, y + 1, 20, 1, row);
    }
    put_text(4, 13, "1988 EDITION");
    put_text(4, 15, "PRESS  START");
    for (x = 0; x < 20; x++) row[x] = T_LAVA_TOP;
    set_bkg_tiles(0, 17, 20, 1, row);
    for (x = 0; x < 10; x++) hide_sprite(x);
    wait_start();
}

static void message_screen(const char *line1, const char *line2) {
    uint8_t i;
    HIDE_WIN;
    for (i = 0; i < 10; i++) hide_sprite(i);
    move_bkg(0, 0);
    clear_bkg();
    put_text((20 - 12) / 2, 6, line1);
    if (line2) put_text(1, 9, line2);
    put_text(4, 14, "PRESS  START");
    wait_start();
}

static void hide_all_sprites(void) {
    uint8_t i;
    for (i = 0; i < 40; i++) hide_sprite(i);
}

// a 1988 home computer loading the game from a floppy disk
static void boot_screen(void) {
    static const char *lines[] = {
        "BRICK BASIC V1.0",
        "64K RAM SYSTEM",
        "",
        "READY.",
        "LOAD\"BRICKPLAY\",8,1",
        "",
        "SEARCHING FOR",
        "BRICKPLAY",
        "LOADING",
        "READY.",
        "RUN",
    };
    uint8_t i, t;
    HIDE_WIN;
    hide_all_sprites();
    move_bkg(0, 0);
    clear_bkg();
    for (i = 0; i < 11; i++) {
        put_text(0, i + 1, lines[i]);
        // the disk drive's clicks while "loading"
        for (t = 0; t < (i == 8 ? 70 : 14); t++) {
            vsync();
            if (i == 8 && (t & 7) == 0) { NR41_REG = 0x3F; NR42_REG = 0x51; NR43_REG = 0x11; NR44_REG = 0xC0; }
            if (joypad() & (J_START | J_A)) return;
        }
    }
    for (t = 0; t < 30; t++) vsync();
}

static void place_cursor(uint8_t sel, uint8_t show) {
    uint8_t x = panel_xy[sel * 2] + 8, y = panel_xy[sel * 2 + 1] + 16, i;
    static const uint8_t props[4] = { 0, S_FLIPX, S_FLIPY, S_FLIPX | S_FLIPY };
    for (i = 0; i < 4; i++) {
        set_sprite_tile(i, SPR_CURSOR);
        set_sprite_prop(i, props[i] | S_PALETTE);
        if (show) move_sprite(i, x + 2 + (i & 1) * 36, y + 2 + (i >> 1) * 44);
        else hide_sprite(i);
    }
}

static void show_map_name(uint8_t sel) {
    const char *nm = stage_names[sel];
    uint8_t row[20], i, n;
    for (i = 0; i < 20; i++) row[i] = ' ';
    set_bkg_tiles(0, 16, 20, 1, row);
    for (n = 0; nm[n]; n++) ;
    put_text((20 - n) / 2, 16, nm);
    put_text(1, 17, cleared[sel] ? "CLEARED!  A: PLAY" : "     A: PLAY      ");
}

// the map select: a big avatar on the left, four numbered map pictures on the right
static uint8_t map_menu(void) {
    uint8_t keys, last, i, t = 0;
    HIDE_WIN;
    hide_all_sprites();
    move_bkg(0, 0);
    set_bkg_tiles(0, 0, 20, 18, menu_map);
    for (i = 0; i < STAGE_COUNT; i++) {
        set_sprite_tile(4 + i, SPR_CHECK);
        set_sprite_prop(4 + i, S_PALETTE);
        if (cleared[i]) move_sprite(4 + i, panel_xy[i * 2] + 8 + 37, panel_xy[i * 2 + 1] + 16 + 37);
    }
    show_map_name(selected);
    last = joypad();
    while (1) {
        vsync();
        t++;
        place_cursor(selected, (t & 31) < 22);
        keys = joypad();
        i = keys & ~last;
        last = keys;
        if (i & (J_LEFT | J_RIGHT)) selected ^= 1;
        if (i & (J_UP | J_DOWN)) selected ^= 2;
        if (i & (J_LEFT | J_RIGHT | J_UP | J_DOWN)) { show_map_name(selected); NR21_REG = 0x80; NR22_REG = 0x61; NR23_REG = 0x9D; NR24_REG = 0x87; }
        if (i & (J_A | J_START)) { sfx_ding(1); break; }
        if (i & J_B) { hide_all_sprites(); return 0xFF; }
    }
    hide_all_sprites();
    return selected;
}

static void start_stage(void) {
    uint8_t i;
    char line[21];
    const char *nm = stage_names[stage];
    // the stage's name card
    HIDE_WIN;
    for (i = 0; i < 10; i++) hide_sprite(i);
    move_bkg(0, 0);
    clear_bkg();
    put_text(8, 6, "MAP");
    line[0] = '1' + stage; line[1] = 0;
    put_text(12, 6, line);
    for (i = 0; nm[i]; i++) ;
    put_text((20 - i) / 2, 9, nm);
    for (i = 0; i < 90; i++) vsync();

    map = stage_maps[stage];
    for (i = 0; i < 32; i++) col_slot[i] = 0xFF;
    spawn_x = (int16_t)stage_start[stage * 2] * 8 * SUB;
    spawn_y = ((int16_t)stage_start[stage * 2 + 1] * 8 + 8 - PH) * SUB;
    spawn();
    cam_x = 0;
    clear_bkg();
    update_camera();
    hud();
    SHOW_WIN;
}

void main(void) {
    uint8_t keys, won, f;
    char line[21];

    DISPLAY_OFF;
    BGP_REG = 0xE4;
    OBP0_REG = 0xE4;
    set_bkg_data(0, BG_TILE_COUNT, bg_tiles);
    set_bkg_data(FONT_BASE, 64, font_tiles);
    set_sprite_data(0, SPRITE_TILE_COUNT, sprite_tiles);
    set_bkg_data(MENU_BASE, MENU_TILE_COUNT, menu_tiles);
    {
        uint8_t row[20], i;
        for (i = 0; i < 20; i++) row[i] = ' ';
        set_win_tiles(0, 0, 20, 1, row);
    }
    move_win(7, 136);                    // the bottom row is the status bar
    sound_init();
    SHOW_BKG;
    SHOW_SPRITES;
    DISPLAY_ON;

    OBP1_REG = 0x00;                      // white, for the menu cursor and ticks
    boot_screen();
    while (1) {
        title_screen();
        while (1) {
            uint8_t pick = map_menu();
            if (pick == 0xFF) break;           // B: back to the title
            stage = pick;
            deaths = 0; ticks = 0; seconds = 0;
            won = 0;
            start_stage();
            while (1) {
                vsync();
                keys = joypad();
                frame_count++;
                // animated lava
                if ((frame_count & 15) == 0) {
                    lava_frame ^= 1;
                    set_bkg_data(T_LAVA_TOP, 1, lava_top_frames + lava_frame * 16);
                }
                if (++ticks >= 60) { ticks = 0; if (seconds < 999) seconds++; hud(); }
                if (dead) {
                    draw_debris();
                    if (++dead_timer > 80) { spawn(); hud(); }
                    continue;
                }
                move_player(keys);
                if (dead) { hud(); continue; }
                update_camera();
                draw_player();
                // the flag: map clear
                if (box_touches(T_FLAG, T_POLE, 0)) {
                    for (f = 0; f < 4; f++) { sfx_ding(f & 1); vsync(); vsync(); vsync(); vsync(); vsync(); vsync(); vsync(); vsync(); }
                    won = 1;
                    break;
                }
                if ((keys & J_START) && (keys & J_SELECT)) break;   // back to the map select
            }
            if (won) {
                char msg[21] = "OOFS 000  TIME 000 ";
                uint8_t i;
                cleared[stage] = 1;
                num_text(line, deaths, 3);
                for (i = 0; i < 3; i++) msg[5 + i] = line[i];
                num_text(line, seconds, 3);
                for (i = 0; i < 3; i++) msg[15 + i] = line[i];
                message_screen(" MAP CLEAR! ", msg);
            }
        }
    }
}
