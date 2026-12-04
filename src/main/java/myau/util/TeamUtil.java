package myau.util;

import myau.Myau;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.network.NetworkPlayerInfo;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityArmorStand;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.scoreboard.ScorePlayerTeam;

import java.awt.*;
import java.util.List;

public class TeamUtil {
    private static final Minecraft mc = Minecraft.getMinecraft();

    /** Whether the entity is still in the client world (an id lookup, not a list scan). */
    public static boolean isEntityLoaded(Entity entity) {
        if (entity == null || entity.isDead || TeamUtil.mc.theWorld == null) return false;
        return TeamUtil.mc.theWorld.getEntityByID(entity.getEntityId()) == entity;
    }

    /** Loaded entities, farthest from the camera first. Sorts on every call. */
    public static List<Entity> getLoadedEntitiesSorted() {
        List<Entity> source = TeamUtil.mc.theWorld.loadedEntityList;
        int n = source.size();
        Entity[] entities = new Entity[n];
        double[] distances = new double[n];
        int[] ids = new int[n];
        int[] order = new int[n];
        for (int i = 0; i < n; i++) {
            Entity entity = source.get(i);
            entities[i] = entity;
            distances[i] = mc.getRenderManager().getDistanceToCamera(entity.posX, entity.posY, entity.posZ);
            ids[i] = entity.getEntityId();
            order[i] = i;
        }
        sortFarthestFirst(order, distances, ids);
        List<Entity> sorted = new java.util.ArrayList<>(n);
        for (int i = 0; i < n; i++) sorted.add(entities[order[i]]);
        return sorted;
    }

    /** Farther first, then lower entity id first; a stable merge sort on primitive keys. */
    private static void sortFarthestFirst(int[] order, double[] distances, int[] ids) {
        int n = order.length;
        if (n < 2) return;
        int[] buffer = new int[n];
        int[] src = order, dst = buffer;
        for (int width = 1; width < n; width <<= 1) {
            for (int lo = 0; lo < n; lo += width << 1) {
                int mid = Math.min(lo + width, n), hi = Math.min(lo + (width << 1), n);
                int a = lo, b = mid, k = lo;
                while (a < mid && b < hi) {
                    int x = src[a], y = src[b];
                    int c = Double.compare(distances[y], distances[x]);
                    if (c == 0) c = Integer.compare(ids[x], ids[y]);
                    dst[k++] = c <= 0 ? src[a++] : src[b++];
                }
                while (a < mid) dst[k++] = src[a++];
                while (b < hi) dst[k++] = src[b++];
            }
            int[] t = src; src = dst; dst = t;
        }
        if (src != order) System.arraycopy(src, 0, order, 0, n);
    }

    private static long renderFrame, sortedFrame = -1;
    private static Object sortedWorld;
    private static List<Entity> sortedForRender = java.util.Collections.emptyList();

    /** Called once per rendered frame (GlassTheme.beginFrame). */
    public static void beginRenderFrame() {
        renderFrame++;
    }

    /** A number that changes every rendered frame, for per-frame caches. */
    public static long renderFrame() {
        return renderFrame;
    }

    // Whether a player is a bot, a friend or a target is asked for by NameTags, ESP, Tracers,
    // Radar and the vanilla name-tag hook, for every player, every frame; the bot test alone
    // walks the whole tab list. None of it changes more than once a game tick.
    private static final class Flags {
        int tick = Integer.MIN_VALUE, known;
        boolean bot, friend, target, sameTeam;
    }

    private static final java.util.concurrent.ConcurrentHashMap<EntityPlayer, Flags> flags = new java.util.concurrent.ConcurrentHashMap<>();
    private static final int BOT = 1, FRIEND = 2, TARGET = 4, SAME_TEAM = 8;
    private static volatile Object flagsWorld;

    /** @return this tick's cache entry for the player, or null when nothing can be cached */
    private static Flags flags(EntityPlayer player) {
        EntityPlayer self = mc.thePlayer;
        if (self == null || player == null) return null;
        if (flagsWorld != mc.theWorld) {
            // New world: the old players (and through them the old world) must not be kept alive.
            flags.clear();
            flagsWorld = mc.theWorld;
        }
        Flags entry = flags.get(player);
        if (entry == null) {
            if (flags.size() > 512) flags.clear();
            entry = new Flags();
            flags.put(player, entry);
        }
        int tick = self.ticksExisted;
        if (entry.tick != tick) {
            entry.known = 0;
            entry.tick = tick;
        }
        return entry;
    }

    private static long sortedWorldTime = Long.MIN_VALUE;
    private static int sortedSize = -1;
    private static Entity sortedFirst, sortedLast;

    /**
     * {@link #getLoadedEntitiesSorted()} shared by every render handler (NameTags, ESP, Tracers,
     * Radar, ItemESP, Indicators each used to sort the whole entity list themselves). Read-only,
     * only for render code. Sorted at most once per game tick: entities move once per tick, and
     * the list is re-sorted at once whenever an entity is added or removed in between (packets
     * are handled every frame), so membership is always current.
     */
    public static List<Entity> getRenderEntitiesSorted() {
        if (mc.theWorld == null) return java.util.Collections.emptyList();
        List<Entity> source = mc.theWorld.loadedEntityList;
        int size = source.size();
        Entity first = size > 0 ? source.get(0) : null, last = size > 0 ? source.get(size - 1) : null;
        long worldTime = mc.theWorld.getTotalWorldTime();
        if (sortedFrame != renderFrame
                && (sortedWorld != mc.theWorld || sortedWorldTime != worldTime || sortedSize != size
                || sortedFirst != first || sortedLast != last)) {
            sortedForRender = java.util.Collections.unmodifiableList(getLoadedEntitiesSorted());
            sortedWorld = mc.theWorld;
            sortedWorldTime = worldTime;
            sortedSize = size;
            sortedFirst = first;
            sortedLast = last;
        }
        sortedFrame = renderFrame;
        return sortedForRender;
    }

    public static float getHealthScore(EntityLivingBase entityLivingBase) {
        return entityLivingBase.getHealth() * (20.0f / (float) entityLivingBase.getTotalArmorValue());
    }

    private static final java.util.regex.Pattern TRAILING_CODE = java.util.regex.Pattern.compile("§\\S$");
    private static final java.util.regex.Pattern RESET_CODE = java.util.regex.Pattern.compile("(?i)§r");

    public static String stripName(Entity entity) {
        String text = TRAILING_CODE.matcher(entity.getDisplayName().getFormattedText()).replaceAll("");
        return RESET_CODE.matcher(text).replaceAll("§f").trim();
    }

    public static Color getTeamColor(EntityPlayer player, float alpha) {
        int colorCode = 0xFFFFFF;
        ScorePlayerTeam playerTeam = (ScorePlayerTeam) player.getTeam();
        if (playerTeam != null) {
            String colorPrefix = FontRenderer.getFormatFromString(playerTeam.getColorPrefix());
            if (colorPrefix.length() >= 2) {
                colorCode = TeamUtil.mc.fontRendererObj.getColorCode(colorPrefix.charAt(1));
            }
        }
        return new Color(colorCode & 0xFFFFFF | (int)(alpha * 255) << 24, true);
    }

    public static boolean isBot(EntityPlayer player) {
        Flags entry = flags(player);
        if (entry == null) return computeBot(player);
        if ((entry.known & BOT) == 0) {
            entry.bot = computeBot(player);
            entry.known |= BOT;
        }
        return entry.bot;
    }

    private static boolean computeBot(EntityPlayer player) {
        if (player == TeamUtil.mc.thePlayer) {
            return false;
        }
        // AntiBot module (off by default): its checks add to the built-in ones
        if (Myau.moduleManager != null) {
            myau.module.modules.AntiBot antiBot = (myau.module.modules.AntiBot) Myau.moduleManager.modules.get(myau.module.modules.AntiBot.class);
            if (antiBot != null && antiBot.isBot(player)) {
                return true;
            }
        }
        NetworkPlayerInfo playerInfo = mc.getNetHandler().getPlayerInfo(player.getName());
        if (playerInfo == null) {
            return true;
        }
        if (!ServerUtil.isHypixel()) return false;
        if (player.getName().startsWith("§k")) {
            return player.isInvisible();
        }
        if (playerInfo.getResponseTime() < 1) {
            return true;
        }
        ScorePlayerTeam playerTeam = playerInfo.getPlayerTeam();
        if (playerTeam == null) return false;
        if (!playerTeam.getTeamName().isEmpty()) return false;
        return playerTeam.getColorPrefix().equals("§c");
    }

    /** Cached per player per tick, like {@link #isBot}: the Teams rules build display names. */
    public static boolean isSameTeam(EntityPlayer player) {
        if (player == TeamUtil.mc.thePlayer) {
            return true;
        }
        Flags entry = flags(player);
        if (entry == null) return computeSameTeam(player);
        if ((entry.known & SAME_TEAM) == 0) {
            entry.sameTeam = computeSameTeam(player);
            entry.known |= SAME_TEAM;
        }
        return entry.sameTeam;
    }

    private static boolean computeSameTeam(EntityPlayer player) {
        // Teams module (off by default): extra team rules (armour colour, name colour ...)
        if (Myau.moduleManager != null) {
            myau.module.modules.Teams teams = (myau.module.modules.Teams) Myau.moduleManager.modules.get(myau.module.modules.Teams.class);
            if (teams != null && teams.isInYourTeam(player)) {
                return true;
            }
        }
        NetworkPlayerInfo selfInfo = mc.getNetHandler().getPlayerInfo(TeamUtil.mc.thePlayer.getUniqueID());
        if (selfInfo == null) {
            return false;
        }
        ScorePlayerTeam selfTeam = selfInfo.getPlayerTeam();
        if (selfTeam == null) {
            return false;
        }
        NetworkPlayerInfo targetInfo = mc.getNetHandler().getPlayerInfo(player.getUniqueID());
        if (targetInfo == null) {
            return false;
        }
        ScorePlayerTeam targetTeam = targetInfo.getPlayerTeam();
        if (targetTeam == null) {
            return false;
        }
        return selfTeam.getColorPrefix().equals(targetTeam.getColorPrefix());
    }

    public static boolean hasTeamColor(EntityLivingBase entity) {
        if (entity == TeamUtil.mc.thePlayer) {
            return true;
        }
        NetworkPlayerInfo selfInfo = mc.getNetHandler().getPlayerInfo(TeamUtil.mc.thePlayer.getUniqueID());
        if (selfInfo == null) {
            return false;
        }
        ScorePlayerTeam selfTeam = selfInfo.getPlayerTeam();
        if (selfTeam == null) {
            return false;
        }
        if (selfTeam.getColorPrefix().length() < 2) {
            return false;
        }
        EntityLivingBase nearestArmorStand = TeamUtil.mc.theWorld.findNearestEntityWithinAABB(EntityArmorStand.class, entity.getEntityBoundingBox(), entity);
        if (nearestArmorStand != null) {
            return nearestArmorStand.getName().contains(selfTeam.getColorPrefix().substring(0, 2));
        }
        return false;
    }

    public static boolean isShop(EntityLivingBase entity) {
        if (entity == TeamUtil.mc.thePlayer) {
            return false;
        }
        EntityLivingBase armorStand = TeamUtil.mc.theWorld.findNearestEntityWithinAABB(EntityArmorStand.class, entity.getEntityBoundingBox(), entity);
        if (armorStand == null) return false;
        String displayName = armorStand.getName();
        if (displayName.contains("RIGHT CLICK")) return true;
        if (displayName.contains("ITEM SHOP")) return true;
        if (displayName.contains("UPGRADES")) return true;
        if (displayName.contains("BANKER")) return true;
        return displayName.contains("STREAK POWERS");
    }

    public static boolean isFriend(EntityPlayer player) {
        Flags entry = flags(player);
        if (entry == null) return Myau.friendManager.isFriend(player.getName());
        if ((entry.known & FRIEND) == 0) {
            entry.friend = Myau.friendManager.isFriend(player.getName());
            entry.known |= FRIEND;
        }
        return entry.friend;
    }

    public static boolean isTarget(EntityPlayer player) {
        Flags entry = flags(player);
        if (entry == null) return Myau.targetManager.isFriend(player.getName());
        if ((entry.known & TARGET) == 0) {
            entry.target = Myau.targetManager.isFriend(player.getName());
            entry.known |= TARGET;
        }
        return entry.target;
    }
}
