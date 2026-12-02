package dev.parkwalkers;

import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;

/**
 * One person. While somebody is watching, a real (AI-less, invulnerable, non-persistent) entity represents
 * them; otherwise they are just numbers. Also holds the personality and live steering state.
 */
final class Npc {
    enum Role { FOLLOWER, STRAGGLER, ORBITER }

    final EntityType type;
    String skin;
    String name;
    Group group;

    // personality (fixed at spawn)
    final Role role;
    final double speedMul;
    /** FOLLOWER: signed offset along the path; STRAGGLER: how far behind. */
    final double along;
    /** Preferred lane across the path, -1..1 of the corridor half-width. */
    final double lane;
    final double orbitR, orbitRate;
    final double f1, p1, f3, p3;
    /** 0.2 (bold) .. 1.0 (jumpy): scales how far away a loud player spooks this person. */
    final double skittish;

    // live state (only meaningful while the group is viewed)
    double x, y, z;
    float yaw;
    double vx, vz;
    double orbitAngle;
    double wx, wz;
    boolean hasWander;
    double pause;
    double stuck;
    int avoidSide = 1;
    double lookTimer;
    float idleYaw;
    // startle state
    double startle, reaction, fx, fz;
    /** Seconds left of standing still and watching a disturbing player; cooldown before they may watch again. */
    double watch, watchCool;
    // debug view (/parkwalk debug): what this person is currently trying to do
    double gx, gz, vmax;
    String mode = "";

    // network state
    private double sx, sy, sz;
    private float syaw;
    private boolean everSent;
    /** The real entity, or null while nobody can see this person. */
    Entity entity;

    Npc(EntityType type, String skin, Role role, double speedMul, double along, double lane,
        double orbitR, double orbitRate) {
        this.type = type;
        this.skin = skin;
        this.role = role;
        this.speedMul = speedMul;
        this.along = along;
        this.lane = lane;
        this.orbitR = orbitR;
        this.orbitRate = orbitRate;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        f1 = freq(r); p1 = phase(r); f3 = freq(r); p3 = phase(r);
        orbitAngle = phase(r);
        skittish = 0.2 + r.nextDouble() * 0.8;
    }

    private static double freq(ThreadLocalRandom r) {
        return 2.0 * Math.PI / ((4.0 + r.nextDouble() * 8.0) * 20.0); // 4-12 s period, per tick
    }

    private static double phase(ThreadLocalRandom r) { return r.nextDouble() * 2.0 * Math.PI; }

    /** (Re)create the entity at the person's current position. Starts hidden; Group shows it to viewers. */
    Entity spawn(World w) {
        despawn();
        Entity e = Appearance.spawn(w, new Location(w, x, y, z, yaw, 0f), type, skin, name, Manager.config.showNames);
        entity = e;
        if (e != null) {
            Manager.npcIds.add(e.getUniqueId());
            markSent();
        }
        return e;
    }

    void despawn() {
        if (entity != null) {
            Manager.npcIds.remove(entity.getUniqueId());
            entity.remove();
            entity = null;
        }
        everSent = false;
    }

    boolean posChanged() {
        return !everSent
                || Math.abs(x - sx) > 0.015 || Math.abs(y - sy) > 0.015 || Math.abs(z - sz) > 0.015
                || Math.abs(M.wrapDegrees(yaw - syaw)) > 1.0f;
    }

    void markSent() {
        sx = x; sy = y; sz = z; syaw = yaw; everSent = true;
    }
}
