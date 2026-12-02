package dev.parkwalkers;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** config/parkwalkers/config.json */
public final class Config {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    // ---- visibility / network ----
    /** Distance (blocks) at which a group becomes visible to a player. */
    public double viewDistance = 48.0;
    /** Extra distance before a group is hidden again (prevents flicker). */
    public double hysteresis = 8.0;
    public int visibilityIntervalTicks = 10;
    /** Individual-movement simulation + packet rate. 2 = 10 Hz. */
    public int moveIntervalTicks = 2;
    /** Hard cap on NPC entities any single player's client is shown. */
    public int maxVisibleNpcsPerPlayer = 200;

    // ---- group pace ----
    /** Group (anchor) walking speed range in blocks/second. Each group rolls one value. */
    public double minSpeed = 1.6;
    public double maxSpeed = 2.8;

    // ---- individual variety ----
    /** Fraction of people who dawdle behind the group. */
    public double slowFraction = 0.2;
    /** Fraction of people who walk fast (half of them circle the group like kids, the rest just stride). */
    public double fastFraction = 0.2;
    /** Of the fast people, the fraction who orbit/loop around their group. */
    public double orbitFraction = 0.5;
    public double slowMultiplierMin = 0.5, slowMultiplierMax = 0.8;
    public double fastMultiplierMin = 1.3, fastMultiplierMax = 1.7;
    /** Max distance (blocks) people drift from their group before hurrying back / the group slows to wait. */
    public double leashRadius = 6.0;

    // ---- avoidance ----
    /** Walk around solid blocks, ledges, water, low ceilings. Turn off for max performance (people then ignore terrain). */
    public boolean blockAvoidance = true;
    /** NPC-to-NPC personal space (blocks). 0 disables. */
    public double separationRadius = 1.0;
    /** Space NPCs give real players (blocks). 0 disables. */
    public double playerAvoidRadius = 1.4;

    // ---- reactions to real players ----
    /** Personal space around a player who is sprinting / jumping / flying. */
    public double playerLoudAvoidRadius = 3.0;
    /** Spook people when a player is loud nearby: they stop, face you, then back away. */
    public boolean startleEnabled = true;
    /** Base distance (blocks) a loud player spooks people. Each person scales it by their own skittishness (0.2-1.0). */
    public double startleRadius = 5.0;
    /** How long (s) people keep backing away after the last disturbance. */
    public double startleSeconds = 2.0;
    /** Top speed (blocks/s) when backing away. */
    public double startleSpeed = 3.2;
    /** A jump/sprint counts as "loud" for this many seconds afterwards. */
    public double loudHoldSeconds = 1.5;
    /** Idle people sometimes turn to look at a player within this distance. 0 disables. */
    public double curiosityRadius = 8.0;
    public double curiosityChance = 0.35;
    /** Stuck people are only teleported back to their group if no player is within this distance; otherwise they keep trying to walk around. */
    public double unstickMinPlayerDistance = 24.0;

    // ---- looks ----
    /** Entity types picked at random per NPC. */
    public List<String> entityTypes = new ArrayList<>(List.of("minecraft:mannequin"));
    /** Java usernames used as skins (mannequin only). Picked at random per NPC. Empty = default skin. */
    public List<String> skins = new ArrayList<>();
    /** Members of one group get different skins when the skin list is big enough. */
    public boolean uniqueSkinsPerGroup = true;
    /** Display names for name tags, picked at random per NPC, independently of the skin. */
    public List<String> names = new ArrayList<>();
    /** Float each person's display name above their head as a name tag (nobody gets one while `names` is empty). */
    public boolean showNames = false;

    // ---- authoring visuals (/parkwalk show, /parkwalk debug) ----
    /** Only draw things within this many blocks of the admin (the client hides particles beyond ~32). */
    public double vizRange = 32.0;
    /** How often the particles are redrawn. 10 = twice a second. */
    public int vizIntervalTicks = 10;
    /** Max particle packets per admin per redraw (keeps big graphs from flooding you). */
    public int vizMaxParticles = 700;

    public List<Rule> population = new ArrayList<>();

    public static final class Rule {
        public String dimension = "minecraft:overworld";
        public int groups = 10;
        public int minSize = 1;
        public int maxSize = 4;
    }

    static String popToJson(List<Rule> rules) {
        return GSON.toJson(rules.toArray(new Rule[0]));
    }

    static List<Rule> popFromJson(String json) {
        Rule[] arr = GSON.fromJson(json, Rule[].class);
        return arr == null ? new ArrayList<>() : new ArrayList<>(List.of(arr));
    }

    public static Config load(Path file) {
        try {
            if (Files.exists(file)) {
                try (Reader r = Files.newBufferedReader(file)) {
                    Config c = GSON.fromJson(r, Config.class);
                    if (c != null) { c.save(file); return c; } // re-save so new options appear in the file
                }
            }
        } catch (Exception e) {
            ParkWalkers.error("Failed to read config, using defaults", e);
        }
        Config c = new Config();
        c.save(file);
        return c;
    }

    public void save(Path file) {
        try (Writer w = Files.newBufferedWriter(file)) {
            GSON.toJson(this, w);
        } catch (Exception e) {
            ParkWalkers.error("Failed to write config", e);
        }
    }
}
