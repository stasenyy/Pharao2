package de.pharao;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/** Der gesamte Spielablauf: Countdown -> Stille -> Urteil -> Jagd -> Fluch -> Pause -> ... -> Pharao. */
public class Game {

    public static final String PREFIX = "&6✦ &e&lPharao &8» &7";
    private static final String LINE = "&6&m                                                ";

    public enum Phase {
        IDLE("Bereit"), COUNTDOWN("Sonnenaufgang"), WAIT("Stille der Wueste"), DRAW("Urteil des Pharao"),
        HUNT("Die Jagd"), CURSE("Fluch des Pharao"), ENDED("Triumph");
        public final String label;
        Phase(String l) { label = l; }
    }

    private final Pharao plugin;
    private Gui gui;
    private final NamespacedKey compassKey;

    private Phase phase = Phase.IDLE;
    private int remaining, total, huntsDone, drawId;
    private World world;
    private BossBar bar;
    private BukkitTask loop;

    private final Set<UUID> alive = new LinkedHashSet<>();
    private final Set<UUID> eliminated = new HashSet<>();
    private final Map<UUID, UUID> targets = new HashMap<>();
    private final Set<UUID> succeeded = new HashSet<>();
    private final Map<UUID, Inventory> roulettes = new HashMap<>();

    public Game(Pharao plugin) {
        this.plugin = plugin;
        this.compassKey = new NamespacedKey(plugin, "kompass");
    }

    public void setGui(Gui gui) { this.gui = gui; }

    // ---------- Getter ----------
    public Phase getPhase() { return phase; }
    public int aliveCount() { return alive.size(); }
    public int getHuntsDone() { return huntsDone; }
    public boolean isAlive(UUID u) { return alive.contains(u); }
    public boolean isEliminated(UUID u) { return eliminated.contains(u); }
    public boolean isParticipant(UUID u) { return alive.contains(u) || eliminated.contains(u); }
    /** Friedenszeit: PvP nur waehrend der Jagd erlaubt. */
    public boolean isPeace() { return phase != Phase.IDLE && phase != Phase.HUNT; }

    // ---------- Helfer ----------
    private int cfgInt(String k) { return plugin.getConfig().getInt(k); }
    private boolean cfgBool(String k) { return plugin.getConfig().getBoolean(k); }
    private void broadcast(String s) { Bukkit.broadcast(Gui.c(s)); }

    private void titleAll(String t, String sub, int in, int stay, int out) {
        Title title = Title.title(Gui.c(t), Gui.c(sub),
                Title.Times.times(Duration.ofMillis(in * 50L), Duration.ofMillis(stay * 50L), Duration.ofMillis(out * 50L)));
        for (Player p : Bukkit.getOnlinePlayers()) p.showTitle(title);
    }

    private void soundAll(Sound s, float vol, float pitch) {
        for (Player p : Bukkit.getOnlinePlayers()) p.playSound(p.getLocation(), s, vol, pitch);
    }

    private String mmss(int s) { return String.format("%d:%02d", s / 60, s % 60); }

    private String nameOf(UUID u) {
        OfflinePlayer op = Bukkit.getOfflinePlayer(u);
        return op.getName() == null ? "???" : op.getName();
    }

    private void bar(String text, BossBar.Color color, float prog) {
        if (bar == null) return;
        bar.name(Gui.c(text));
        bar.color(color);
        bar.progress(Math.max(0f, Math.min(1f, prog)));
    }

    private boolean valid(int id, Phase expected) { return phase == expected && drawId == id; }

    // ---------- Start / Stop / Skip ----------
    public String start(CommandSender sender) {
        if (phase != Phase.IDLE) return "Es laeuft bereits ein Spiel.";
        List<Player> players = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) if (p.getGameMode() != GameMode.SPECTATOR) players.add(p);
        if (players.size() < 2) return "Mindestens 2 Mitspieler noetig (Zuschauer zaehlen nicht).";

        Location center = sender instanceof Player sp ? sp.getLocation() : players.get(0).getWorld().getSpawnLocation();
        world = center.getWorld();

        alive.clear(); eliminated.clear(); targets.clear(); succeeded.clear();
        for (Player p : players) alive.add(p.getUniqueId());
        huntsDone = 0;
        drawId++;
        gui.clearCache();

        WorldBorder wb = world.getWorldBorder();
        wb.setCenter(center);
        wb.setSize(plugin.getConfig().getDouble("border-start"));

        if (cfgBool("teleport-start")) for (Player p : players) p.teleport(center);

        bar = BossBar.bossBar(Gui.c("&6☀ Sonnenaufgang"), 1f, BossBar.Color.YELLOW, BossBar.Overlay.NOTCHED_10);
        for (Player p : Bukkit.getOnlinePlayers()) p.showBossBar(bar);

        broadcast(LINE);
        broadcast("&6☀ &e&lDER FLUCH DES PHARAO &6☀");
        broadcast("&7  " + players.size() + " Spieler betreten die Wueste. Moege Anubis gnaedig sein.");
        broadcast(LINE);

        phase = Phase.COUNTDOWN;
        total = remaining = 5;
        loop = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 0L, 20L);
        return null;
    }

    public String skip() {
        switch (phase) {
            case COUNTDOWN, WAIT, HUNT -> { remaining = 0; return null; }
            case IDLE -> { return "Es laeuft kein Spiel."; }
            default -> { return "Diese Phase laesst sich nicht ueberspringen."; }
        }
    }

    public void stop() {
        drawId++;
        cleanup();
    }

    private void cleanup() {
        if (loop != null) { loop.cancel(); loop = null; }
        closeRoulettes();
        removeAllCompasses();
        if (bar != null) {
            for (Player p : Bukkit.getOnlinePlayers()) p.hideBossBar(bar);
            bar = null;
        }
        if (world != null) world.getWorldBorder().reset();
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.setGlowing(false);
            if (eliminated.contains(p.getUniqueId()) && p.getGameMode() == GameMode.SPECTATOR) p.setGameMode(GameMode.SURVIVAL);
        }
        alive.clear(); eliminated.clear(); targets.clear(); succeeded.clear();
        phase = Phase.IDLE;
        huntsDone = 0;
    }

    // ---------- Tick ----------
    private void tick() {
        switch (phase) {
            case COUNTDOWN -> tickCountdown();
            case WAIT -> tickWait();
            case HUNT -> tickHunt();
            default -> { }
        }
    }

    private void tickCountdown() {
        if (remaining > 0) {
            int n = remaining;
            titleAll((n % 2 == 0 ? "&e&l" : "&6&l") + n, "&7Die Reise in die Wueste beginnt ...", 0, 20, 5);
            soundAll(Sound.BLOCK_NOTE_BLOCK_PLING, 0.8f, 0.6f + (5 - n) * 0.2f);
            bar("&6☀ Sonnenaufgang &8» &e" + n, BossBar.Color.YELLOW, n / 5f);
            remaining--;
        } else {
            beginJourney();
        }
    }

    private void beginJourney() {
        world.getWorldBorder().setSize(cfgInt("border-end"), 30L);
        titleAll("&6&l☀ DIE WUESTE ERWACHT ☀", "&7Die Grenze oeffnet sich ...", 10, 50, 15);
        soundAll(Sound.ENTITY_ENDER_DRAGON_GROWL, 0.7f, 0.8f);
        broadcast(PREFIX + "Die Wueste waechst. In &e" + cfgInt("first-wait-minutes") + " Minuten &7faellt das erste Urteil.");
        broadcast(PREFIX + "&eFriedenszeit&7: Nur waehrend der Jagd darf gekaempft werden.");
        phase = Phase.WAIT;
        total = remaining = cfgInt("first-wait-minutes") * 60;
    }

    private void tickWait() {
        if (remaining <= 0) { startDraw(); return; }
        bar("&e☀ Stille der Wueste &8» &6" + mmss(remaining), BossBar.Color.YELLOW, remaining / (float) total);
        if (remaining <= 5) {
            titleAll("&6&l" + remaining, "&7Das Urteil des Pharao naht ...", 0, 20, 5);
            soundAll(Sound.BLOCK_NOTE_BLOCK_PLING, 0.7f, 0.8f + (5 - remaining) * 0.15f);
        }
        remaining--;
    }

    // ---------- Urteil (Auslosung) ----------
    private void startDraw() {
        phase = Phase.DRAW;
        int id = ++drawId;

        // Ein einziger Ring: jeder hat genau ein Opfer, keiner sich selbst
        List<UUID> order = new ArrayList<>(alive);
        java.util.Collections.shuffle(order);
        targets.clear(); succeeded.clear();
        for (int i = 0; i < order.size(); i++) targets.put(order.get(i), order.get((i + 1) % order.size()));

        bar("&5☀ Das Urteil des Pharao", BossBar.Color.PURPLE, 1f);
        titleAll("&6&l☀ DAS URTEIL ☀", "&7Der Pharao waehlt eure Beute ...", 10, 50, 10);
        soundAll(Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.6f, 0.7f);

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (valid(id, Phase.DRAW)) startRoulette(id);
        }, 70L);
    }

    private List<UUID> buildSeq(UUID self, int n) {
        List<UUID> others = new ArrayList<>();
        for (UUID u : alive) if (!u.equals(self)) others.add(u);
        UUID tg = targets.get(self);
        if (others.isEmpty()) others.add(tg);
        int len = n + 9;
        List<UUID> seq = new ArrayList<>(len);
        ThreadLocalRandom r = ThreadLocalRandom.current();
        UUID prev = null;
        for (int i = 0; i < len; i++) {
            UUID pick = others.get(r.nextInt(others.size()));
            int guard = 0;
            while (others.size() > 1 && pick.equals(prev) && guard++ < 12) pick = others.get(r.nextInt(others.size()));
            seq.add(pick);
            prev = pick;
        }
        seq.set(n + 3, tg); // Mitte der letzten Frame (Frame n-1, Mitte = Index n-1+4)
        return seq;
    }

    private void startRoulette(int id) {
        final int n = 28;
        roulettes.clear();
        Map<UUID, List<UUID>> seqs = new HashMap<>();
        for (UUID u : alive) {
            Player p = Bukkit.getPlayer(u);
            if (p == null || targets.get(u) == null) continue;
            List<UUID> seq = buildSeq(u, n);
            Inventory inv = Gui.createRoulette();
            gui.frame(inv, seq, 0);
            p.openInventory(inv);
            roulettes.put(u, inv);
            seqs.put(u, seq);
        }
        int t = 0;
        for (int f = 0; f < n; f++) {
            final int frame = f;
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!valid(id, Phase.DRAW)) return;
                for (Map.Entry<UUID, Inventory> en : roulettes.entrySet()) {
                    Player p = Bukkit.getPlayer(en.getKey());
                    if (p == null) continue;
                    gui.frame(en.getValue(), seqs.get(en.getKey()), frame);
                    p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.7f, 0.7f + frame * 0.025f);
                }
            }, t);
            t += 1 + (f * f) / 90; // wird immer langsamer
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> reveal(id), t + 12L);
    }

    private void reveal(int id) {
        if (!valid(id, Phase.DRAW)) return;
        for (UUID u : new ArrayList<>(roulettes.keySet())) {
            Player p = Bukkit.getPlayer(u);
            UUID tg = targets.get(u);
            if (p == null || tg == null) continue;
            String tn = nameOf(tg);
            p.showTitle(Title.title(Gui.c("&6&l☀ DEIN OPFER ☀"), Gui.c("&e&l" + tn),
                    Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(3), Duration.ofMillis(500))));
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 0.6f);
            p.playSound(p.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 1f, 1f);
            p.sendMessage(Gui.c(PREFIX + "Dein Opfer ist &6&l" + tn + "&7. Du hast &e" + cfgInt("hunt-minutes") + " Minuten&7."));
            giveCompass(p);
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!valid(id, Phase.DRAW)) return;
            closeRoulettes();
            beginHunt();
        }, 60L);
    }

    private void closeRoulettes() {
        for (Map.Entry<UUID, Inventory> en : roulettes.entrySet()) {
            Player p = Bukkit.getPlayer(en.getKey());
            if (p != null && p.getOpenInventory().getTopInventory() == en.getValue()) p.closeInventory();
        }
        roulettes.clear();
    }

    // ---------- Jagd ----------
    private void beginHunt() {
        phase = Phase.HUNT;
        total = remaining = cfgInt("hunt-minutes") * 60;
        titleAll("&4&l☀ DIE JAGD BEGINNT ☀", "&7Erlege dein Opfer - oder der Fluch trifft dich", 10, 50, 15);
        soundAll(Sound.ENTITY_WITHER_SPAWN, 0.5f, 1f);
        broadcast(PREFIX + "&cDie Jagd hat begonnen! &7Wer sein Opfer verfehlt, den holt der Fluch.");
    }

    private void tickHunt() {
        if (remaining <= 0) { endHunt(); return; }
        bar("&c☠ Die Jagd &8» &6" + mmss(remaining), BossBar.Color.RED, remaining / (float) total);
        boolean showDist = cfgBool("distance");

        for (UUID h : new ArrayList<>(alive)) {
            Player p = Bukkit.getPlayer(h);
            UUID tid = targets.get(h);
            if (p == null || tid == null) continue;

            if (!alive.contains(tid)) {
                if (succeeded.add(h)) {
                    p.sendMessage(Gui.c(PREFIX + "&aDein Opfer ist gefallen - der Pharao ist zufrieden."));
                    p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.2f);
                    p.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 200, 1));
                    p.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, 1200, 1));
                }
                p.sendActionBar(Gui.c("&a✔ Das Urteil ist vollstreckt &8- &7warte auf die naechste Runde"));
                continue;
            }

            Player t = Bukkit.getPlayer(tid);
            if (t == null) continue;
            if (p.getWorld().equals(t.getWorld())) {
                p.setCompassTarget(t.getLocation());
                if (showDist) {
                    int d = (int) p.getLocation().distance(t.getLocation());
                    p.sendActionBar(Gui.c("&6☀ Opfer: &e" + t.getName() + " &8» &b" + d + " Bloecke"));
                }
            } else if (showDist) {
                p.sendActionBar(Gui.c("&6☀ Opfer: &e" + t.getName() + " &8» &7in einer anderen Dimension"));
            }

            if (remaining <= 10) {
                p.showTitle(Title.title(Gui.c("&c&l" + remaining), Gui.c("&7Der Fluch naht ..."),
                        Title.Times.times(Duration.ZERO, Duration.ofMillis(1000), Duration.ofMillis(200))));
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.6f, 0.5f);
            }
        }
        remaining--;
    }

    private void endHunt() {
        phase = Phase.CURSE;
        int id = ++drawId;
        huntsDone++;
        removeAllCompasses();
        bar("&4☠ Der Fluch des Pharao", BossBar.Color.PURPLE, 1f);

        List<UUID> failers = new ArrayList<>();
        for (UUID u : alive) if (!succeeded.contains(u) && targets.get(u) != null && alive.contains(targets.get(u))) failers.add(u);

        if (failers.isEmpty()) {
            titleAll("&6&l✔ DER PHARAO IST ZUFRIEDEN", "&7Alle Opfer wurden erbracht", 10, 50, 15);
            soundAll(Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1f);
            afterCurse(id, 70L);
            return;
        }

        titleAll("&4&l☠ DER FLUCH DES PHARAO ☠", "&cWer seine Beute verfehlt, ist verloren", 10, 60, 10);
        soundAll(Sound.ENTITY_WITHER_SPAWN, 0.7f, 0.6f);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!valid(id, Phase.CURSE)) return;
            for (UUID u : failers) curse(u);
            afterCurse(id, 70L);
        }, 70L);
    }

    private void curse(UUID u) {
        Player p = Bukkit.getPlayer(u);
        String name = nameOf(u);
        alive.remove(u);
        eliminated.add(u);
        broadcast("&4☠ &c" + name + " &7wurde vom Fluch des Pharao verschlungen.");
        if (p != null) {
            p.getWorld().strikeLightningEffect(p.getLocation());
            p.setHealth(0.0);
        }
        if (cfgBool("curse-ban")) {
            Bukkit.getScheduler().runTaskLater(plugin, () ->
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "ban " + name + " Fluch des Pharao"), 60L);
        }
    }

    private void afterCurse(int id, long delay) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!valid(id, Phase.CURSE)) return;
            if (alive.size() <= 1) { finish(); return; }
            int pause = cfgInt("pause-minutes") + (huntsDone - 1) * cfgInt("pause-grow-minutes");
            targets.clear(); succeeded.clear();
            phase = Phase.WAIT;
            total = remaining = pause * 60;
            broadcast(PREFIX + "Noch &e" + alive.size() + " Pharaonen &7im Rennen. Naechstes Urteil in &e" + pause + " Minuten&7.");
        }, delay);
    }

    // ---------- Tod / Quit / Join ----------
    public void onDeath(Player victim, Player killer) {
        UUID v = victim.getUniqueId();
        if (!alive.contains(v)) return;
        alive.remove(v);
        eliminated.add(v);

        String vn = victim.getName();
        boolean huntKill = phase == Phase.HUNT && killer != null && v.equals(targets.get(killer.getUniqueId()));

        if (huntKill) {
            if (cfgBool("kill-display")) {
                titleAll("&c&l☠ " + vn, "&7geopfert von &6&l" + killer.getName(), 5, 50, 15);
                broadcast(LINE);
                broadcast("&6☀ &e&lDas Urteil ist vollstreckt &6☀");
                broadcast("&7  &e" + killer.getName() + " &7hat &c" + vn + " &7dem Pharao geopfert.");
                broadcast(LINE);
                soundAll(Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.8f, 1f);
            } else {
                broadcast("&8☠ &e" + killer.getName() + " &7hat &c" + vn + " &7geopfert.");
            }
        } else if (killer != null) {
            broadcast("&8☠ &c" + vn + " &7wurde von &e" + killer.getName() + " &7erschlagen.");
        } else {
            broadcast("&8☠ &c" + vn + " &7ist in der Wueste gefallen.");
        }
        broadcast(PREFIX + "Noch &e" + alive.size() + " &7Pharaonen im Rennen.");
        Bukkit.getScheduler().runTask(plugin, this::checkWinner);
    }

    public void onQuit(Player p) {
        UUID u = p.getUniqueId();
        if (!alive.remove(u)) return;
        eliminated.add(u);
        broadcast("&8☠ &c" + p.getName() + " &7hat die Wueste verlassen.");
        Bukkit.getScheduler().runTask(plugin, this::checkWinner);
    }

    public void onJoin(Player p) {
        if (phase == Phase.IDLE) return;
        if (bar != null) p.showBossBar(bar);
        UUID u = p.getUniqueId();
        if (!alive.contains(u) && p.getGameMode() != GameMode.SPECTATOR) {
            eliminated.add(u);
            p.setGameMode(GameMode.SPECTATOR);
            p.sendMessage(Gui.c(PREFIX + "Ein Spiel laeuft - du schaust zu."));
        }
    }

    public void spectatorLater(Player p) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> { if (p.isOnline() && p.isDead()) p.spigot().respawn(); }, 2L);
        Bukkit.getScheduler().runTaskLater(plugin, () -> { if (p.isOnline() && !p.isDead()) p.setGameMode(GameMode.SPECTATOR); }, 6L);
    }

    private void checkWinner() {
        boolean running = phase == Phase.COUNTDOWN || phase == Phase.WAIT || phase == Phase.DRAW || phase == Phase.HUNT;
        if (running && alive.size() <= 1) finish();
    }

    // ---------- Gewinner ----------
    private void finish() {
        if (loop != null) { loop.cancel(); loop = null; }
        closeRoulettes();
        removeAllCompasses();
        phase = Phase.ENDED;
        int id = ++drawId;

        UUID w = alive.isEmpty() ? null : alive.iterator().next();
        Player wp = w == null ? null : Bukkit.getPlayer(w);
        if (wp == null) {
            broadcast(PREFIX + "Der Pharao hat alle verschlungen. Niemand hat gewonnen.");
            Bukkit.getScheduler().runTaskLater(plugin, () -> { if (valid(id, Phase.ENDED)) cleanup(); }, 100L);
            return;
        }

        bar("&6☀ Der neue Pharao: &e" + wp.getName(), BossBar.Color.YELLOW, 1f);
        titleAll("&6&l☀ DER NEUE PHARAO ☀", "&e&l" + wp.getName(), 10, 100, 20);
        broadcast(LINE);
        broadcast("&6☀ &e&l" + wp.getName() + " &6herrscht nun ueber die Wueste! ☀");
        broadcast("&7  Alle Knie beugen sich vor dem neuen Pharao.");
        broadcast(LINE);
        soundAll(Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
        soundAll(Sound.BLOCK_BEACON_ACTIVATE, 1f, 1.2f);
        wp.setGlowing(true);

        new BukkitRunnable() {
            int t = 0;
            @Override public void run() {
                Player pl = Bukkit.getPlayer(w);
                if (phase != Phase.ENDED || drawId != id || pl == null || t > 75) { cancel(); return; }
                Location base = pl.getLocation();
                World wd = base.getWorld();
                for (int k = 0; k < 3; k++) {
                    double ang = t * 0.45 + k * (2 * Math.PI / 3);
                    double y = (t % 20) * 0.12;
                    Location l = base.clone().add(Math.cos(ang) * 1.3, y, Math.sin(ang) * 1.3);
                    wd.spawnParticle(Particle.FLAME, l, 2, 0.02, 0.02, 0.02, 0.0);
                    wd.spawnParticle(Particle.END_ROD, l, 1, 0, 0, 0, 0.0);
                }
                if (t % 5 == 0) {
                    ThreadLocalRandom r = ThreadLocalRandom.current();
                    Location fl = base.clone().add(r.nextDouble(-4, 4), 0, r.nextDouble(-4, 4));
                    wd.spawn(fl, Firework.class, fw -> {
                        FireworkMeta meta = fw.getFireworkMeta();
                        meta.addEffect(FireworkEffect.builder()
                                .with(FireworkEffect.Type.BALL_LARGE)
                                .withColor(Color.fromRGB(255, 193, 7), Color.YELLOW)
                                .withFade(Color.ORANGE)
                                .flicker(true).build());
                        meta.setPower(1);
                        fw.setFireworkMeta(meta);
                    });
                }
                t++;
            }
        }.runTaskTimer(plugin, 0L, 4L);

        Bukkit.getScheduler().runTaskLater(plugin, () -> { if (valid(id, Phase.ENDED)) cleanup(); }, 340L);
    }

    // ---------- Kompass ----------
    public boolean isCompass(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return false;
        return it.getItemMeta().getPersistentDataContainer().has(compassKey, PersistentDataType.BYTE);
    }

    private void giveCompass(Player p) {
        removeCompass(p);
        ItemStack it = Gui.item(Material.COMPASS, "&6☀ Skarabaeus-Kompass", "&7Zeigt den Weg zu deinem Opfer.");
        ItemMeta meta = it.getItemMeta();
        meta.getPersistentDataContainer().set(compassKey, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(meta);
        p.getInventory().addItem(it).values().forEach(left -> p.getWorld().dropItem(p.getLocation(), left));
    }

    private void removeCompass(Player p) {
        ItemStack[] contents = p.getInventory().getContents();
        for (int i = 0; i < contents.length; i++) {
            if (isCompass(contents[i])) p.getInventory().setItem(i, null);
        }
    }

    private void removeAllCompasses() {
        for (Player p : Bukkit.getOnlinePlayers()) removeCompass(p);
    }
}
