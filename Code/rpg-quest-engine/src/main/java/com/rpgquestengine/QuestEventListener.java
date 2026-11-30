package com.rpgquestengine;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.ItemFishedEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@Mod.EventBusSubscriber(modid = RPGQuestEngine.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public class QuestEventListener {

    private static java.util.Set<String> carryOnForbiddenEntities;

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        ensureCarryOnBlacklist();
        PartyManager.loadParties();
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onEntityInteractPre(PlayerInteractEvent.EntityInteract event) {
        ensureCarryOnBlacklist();
        if (event.getTarget() instanceof LivingEntity living && event.getEntity() != null) {
            ResourceLocation typeId = ForgeRegistries.ENTITY_TYPES.getKey(living.getType());
            boolean isEasyNpc = typeId != null && "easy_npc".equals(typeId.getNamespace());
            boolean hasNpcTag = living.getTags().stream().anyMatch(t -> t.startsWith("npc_"));
            if ((isEasyNpc || hasNpcTag) && event.getEntity().isShiftKeyDown() && !event.getEntity().isCreative()) {
                event.setCanceled(true);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static void ensureCarryOnBlacklist() {
        try {
            if (carryOnForbiddenEntities != null && carryOnForbiddenEntities.contains("easy_npc:humanoid")) {
                return;
            }
            Class<?> lh = Class.forName("tschipp.carryon.common.config.ListHandler");
            var fEnt = lh.getDeclaredField("FORBIDDEN_ENTITIES");
            fEnt.setAccessible(true);
            java.util.Set<String> forbidden = (java.util.Set<String>) fEnt.get(null);

            var fStack = lh.getDeclaredField("FORBIDDEN_STACKING");
            fStack.setAccessible(true);
            java.util.Set<String> forbiddenStack = (java.util.Set<String>) fStack.get(null);

            if (forbidden != null || forbiddenStack != null) {
                for (ResourceLocation key : ForgeRegistries.ENTITY_TYPES.getKeys()) {
                    if ("easy_npc".equals(key.getNamespace())) {
                        String id = key.toString();
                        if (forbidden != null) forbidden.add(id);
                        if (forbiddenStack != null) forbiddenStack.add(id);
                    }
                }
                if (forbidden != null) carryOnForbiddenEntities = forbidden;
            }
            var fTags = lh.getDeclaredField("FORBIDDEN_ENTITIES_TAGS");
            fTags.setAccessible(true);
            List<TagKey<EntityType<?>>> tags = (List<TagKey<EntityType<?>>>) fTags.get(null);
            TagKey<EntityType<?>> blacklistTag = TagKey.create(Registries.ENTITY_TYPE, new ResourceLocation("carryon", "entity_blacklist"));
            if (tags != null && !tags.contains(blacklistTag)) {
                tags.add(blacklistTag);
            }
        } catch (Throwable ignored) {
        }
    }

    private static final net.minecraft.tags.TagKey<net.minecraft.world.level.block.Block> FORGE_IRON_ORE_TAG =
            net.minecraft.tags.BlockTags.create(new ResourceLocation("forge", "ores/iron"));

    @SubscribeEvent
    public static void onBlockBreak(BlockEvent.BreakEvent event) {
        Player player = event.getPlayer();
        if (player instanceof ServerPlayer sp && !player.isCreative()) {
            DailyQuestManager.onTaskProgress(sp, "MINE_BLOCK", 1);
            ResourceLocation blockId = ForgeRegistries.BLOCKS.getKey(event.getState().getBlock());
            if (blockId != null) {
                String bId = blockId.toString();
                incrementQuestTarget(sp, "MINE", bId);
                if (bId.startsWith("minecraft:deepslate_") && bId.endsWith("_ore")) {
                    incrementQuestTarget(sp, "MINE", "minecraft:" + bId.substring("minecraft:deepslate_".length()));
                } else if (!"minecraft:iron_ore".equals(bId)
                        && (bId.contains("iron_ore") || event.getState().is(FORGE_IRON_ORE_TAG))) {
                    incrementQuestTarget(sp, "MINE", "minecraft:iron_ore");
                }
            }
        }
    }

    @SubscribeEvent
    public static void onItemCrafted(PlayerEvent.ItemCraftedEvent event) {
        Player player = event.getEntity();
        if (player instanceof ServerPlayer sp) {
            ItemStack stack = event.getCrafting();
            if (!stack.isEmpty()) {
                DailyQuestManager.onTaskProgress(sp, "CRAFT_ITEM", stack.getCount());
                ResourceLocation itemId = ForgeRegistries.ITEMS.getKey(stack.getItem());
                if (itemId != null) {
                    incrementQuestTarget(sp, "CRAFT", itemId.toString(), stack.getCount());
                    if ("minecraft:bread".equals(itemId.toString())) {
                        incrementQuestTarget(sp, "SMELT", "minecraft:bread", stack.getCount());
                    }
                }
            }
        }
    }

    @SubscribeEvent
    public static void onItemFished(ItemFishedEvent event) {
        Player player = event.getEntity();
        if (player instanceof ServerPlayer sp) {
            List<ItemStack> drops = event.getDrops();
            for (ItemStack stack : drops) {
                ResourceLocation itemId = ForgeRegistries.ITEMS.getKey(stack.getItem());
                if (itemId != null) {
                    incrementQuestTarget(sp, "FISH", itemId.toString(), stack.getCount());
                }
            }
            incrementQuestTarget(sp, "FISH", "any", 1);
        }
    }

    @SubscribeEvent
    public static void onEntityKilled(LivingDeathEvent event) {
        ServerPlayer sp = resolvePlayerKiller(event.getSource(), event.getEntity());
        if (sp != null) {
            LivingEntity victim = event.getEntity();
            if (victim instanceof net.minecraft.world.entity.monster.Enemy) {
                DailyQuestManager.onTaskProgress(sp, "KILL_HOSTILE", 1);
            }
            if (victim.getType() == net.minecraft.world.entity.EntityType.WITHER) {
                ChallengeManager.onWitherKilled(sp);
            }
            if (victim.getType() == net.minecraft.world.entity.EntityType.WARDEN) {
                ChallengeManager.onWardenKilled(sp);
            }
            if (victim.getType() == net.minecraft.world.entity.EntityType.ZOMBIE) {
                ChallengeManager.onEndermanKilled(sp);
            }
            ResourceLocation entityId = ForgeRegistries.ENTITY_TYPES.getKey(victim.getType());
            if (entityId != null) {
                incrementQuestTarget(sp, "KILL", entityId.toString());
                if (isBowOrProjectileKill(event.getSource(), sp)) {
                    incrementQuestTarget(sp, "KILL_BOW", entityId.toString());
                }
            }

            // Soporte para jefes multipart (ej. Ice and Fire, Cataclysm)
            if (victim.getVehicle() instanceof LivingEntity parentLiving) {
                ResourceLocation parentId = ForgeRegistries.ENTITY_TYPES.getKey(parentLiving.getType());
                if (parentId != null && !parentId.equals(entityId)) {
                    incrementQuestTarget(sp, "KILL", parentId.toString());
                }
            }
        }
    }

    private static boolean isBowOrProjectileKill(net.minecraft.world.damagesource.DamageSource source, ServerPlayer sp) {
        if (source.getDirectEntity() instanceof net.minecraft.world.entity.projectile.AbstractArrow) {
            return true;
        }
        ItemStack main = sp.getMainHandItem();
        ItemStack off = sp.getOffhandItem();
        if (main.getItem() instanceof net.minecraft.world.item.ProjectileWeaponItem
                || off.getItem() instanceof net.minecraft.world.item.ProjectileWeaponItem) {
            return true;
        }
        ResourceLocation mainId = ForgeRegistries.ITEMS.getKey(main.getItem());
        return mainId != null && mainId.getPath().contains("bow");
    }

    private static ServerPlayer resolvePlayerKiller(net.minecraft.world.damagesource.DamageSource source, LivingEntity victim) {
        // 1. Causa directa o indirecta
        if (source.getEntity() instanceof ServerPlayer sp) {
            return sp;
        }
        if (source.getDirectEntity() instanceof ServerPlayer sp) {
            return sp;
        }

        // 2. Proyectil lanzado por jugador (flecha, tridente, magia de mods)
        if (source.getDirectEntity() instanceof net.minecraft.world.entity.projectile.Projectile proj) {
            if (proj.getOwner() instanceof ServerPlayer sp) {
                return sp;
            }
        }

        // 3. Mascota o invocación domesticada (lobo, minion de magia)
        if (source.getEntity() instanceof net.minecraft.world.entity.TamableAnimal tamable) {
            if (tamable.getOwner() instanceof ServerPlayer sp) {
                return sp;
            }
        }

        // 4. Último jugador que le hizo daño reciente (dentro de los últimos segundos)
        if (victim.getLastHurtByMob() instanceof ServerPlayer sp) {
            return sp;
        }
        if (victim.getKillCredit() instanceof ServerPlayer sp) {
            return sp;
        }

        // 5. Daño sin atacante (espinas/reflejo de mods, DoT): último jugador que lo golpeó en 60 s
        LastHit lh = LAST_PLAYER_HIT.remove(victim.getUUID());
        if (lh != null && victim.level().getGameTime() - lh.tick <= 1200L
                && victim.getServer() != null) {
            return victim.getServer().getPlayerList().getPlayer(lh.player);
        }
        return null;
    }

    private record LastHit(java.util.UUID player, long tick) {}
    private static final java.util.Map<java.util.UUID, LastHit> LAST_PLAYER_HIT = new java.util.concurrent.ConcurrentHashMap<>();

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onAnyHurtTrackPlayer(net.minecraftforge.event.entity.living.LivingHurtEvent event) {
        LivingEntity victim = event.getEntity();
        if (victim.level().isClientSide || victim instanceof net.minecraft.world.entity.player.Player) return;
        net.minecraft.world.damagesource.DamageSource src = event.getSource();
        ServerPlayer sp = null;
        if (src.getEntity() instanceof ServerPlayer p) sp = p;
        else if (src.getDirectEntity() instanceof net.minecraft.world.entity.projectile.Projectile proj
                && proj.getOwner() instanceof ServerPlayer p) sp = p;
        if (sp == null) return;
        if (LAST_PLAYER_HIT.size() > 4096) LAST_PLAYER_HIT.clear();
        LAST_PLAYER_HIT.put(victim.getUUID(), new LastHit(sp.getUUID(), victim.level().getGameTime()));
    }

    @SubscribeEvent
    public static void onStartTracking(PlayerEvent.StartTracking event) {
        if (event.getEntity() instanceof ServerPlayer sp && event.getTarget() instanceof LivingEntity living) {
            Set<String> tags = living.getTags();
            if (tags != null && !tags.isEmpty()) {
                NetworkHandler.CHANNEL.send(
                        PacketDistributor.PLAYER.with(() -> sp),
                        new SyncEntityTagsPacket(living.getId(), new ArrayList<>(tags))
                );
            }
        }
    }

    @SubscribeEvent(receiveCanceled = true)
    public static void onEntityInteract(PlayerInteractEvent.EntityInteract event) {
        ensureCarryOnBlacklist();
        if (event.getTarget() instanceof LivingEntity living) {
            if (event.getLevel().isClientSide()) {
                String name = living.getName().getString();
                ClientQuestData.rememberNpcPosition(name, living.getX(), living.getZ());
                if (living.getCustomName() != null) {
                    ClientQuestData.rememberNpcPosition(living.getCustomName().getString(), living.getX(), living.getZ());
                }
                for (String tag : living.getTags()) {
                    ClientQuestData.rememberNpcPosition(tag, living.getX(), living.getZ());
                }
            } else if (event.getEntity() instanceof ServerPlayer sp) {
                // Reproducir sonido temático de aldeano según tipo/profesión (cooldown de 1.4s)
                playNpcInteractSound(sp, living);

                // LADO SERVIDOR: Recordar siempre la última entidad con la que interactuó el jugador
                String entityUuid = living.getStringUUID();
                String entityName = living.getName().getString();
                String customName = living.getCustomName() != null ? living.getCustomName().getString() : "";
                long posX = (long) living.getX();
                long posZ = (long) living.getZ();

                // 1. Guardar referencia temporal del último NPC interactuado
                for (String t : new java.util.ArrayList<>(RPGQuestEngine.getAllQuestTags(sp))) {
                    if (t.startsWith("rqe_last_npc_")) {
                        RPGQuestEngine.removeQuestTag(sp, t);
                    }
                }
                RPGQuestEngine.addQuestTag(sp, "rqe_last_npc_" + entityUuid + "_" + posX + "_" + posZ);

                // 2. Evaluar objetivos de hablar / entregar a este NPC (TALK / DELIVER)
                for (QuestDefinition q : QuestConfig.QUESTS) {
                    if (RPGQuestEngine.getAllQuestTags(sp).contains(q.activeTag) && !RPGQuestEngine.getAllQuestTags(sp).contains(q.completedTag)) {
                        for (int sIdx = 0; sIdx < q.stages.size(); sIdx++) {
                            QuestDefinition.QuestStage stage = q.stages.get(sIdx);
                            String stType = stage.type != null ? stage.type.toUpperCase() : "";
                            if ("TALK".equals(stType) || "DELIVER".equals(stType)) {
                                boolean targetMatch = false;
                                if (stage.target != null && !stage.target.isEmpty()) {
                                    if ("any".equalsIgnoreCase(stage.target)) targetMatch = true;
                                    for (String entTag : living.getTags()) {
                                        if (entTag.equalsIgnoreCase(stage.target)) { targetMatch = true; break; }
                                    }
                                    if (!targetMatch) {
                                        String tNorm = java.text.Normalizer.normalize(stage.target, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase();
                                        String eNorm = java.text.Normalizer.normalize(entityName, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase();
                                        String cNorm = java.text.Normalizer.normalize(customName, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase();
                                        if (eNorm.contains(tNorm) || cNorm.contains(tNorm) || tNorm.contains(eNorm)) targetMatch = true;
                                    }
                                }
                                if (targetMatch) {
                                    String internalKey = RPGQuestEngine.getInternalScoreKey(q.id, sIdx, stage.type);
                                    RPGQuestEngine.setInternalScore(sp, internalKey, 1);
                                    if (PartyManager.getParty(sp.getUUID()) != null) {
                                        boolean isRep = "REPEATABLE".equalsIgnoreCase(q.category);
                                        for (ServerPlayer mate : PartyManager.getOnlineMembers(sp)) {
                                            if (mate != sp && mate.serverLevel().dimension().equals(sp.serverLevel().dimension())
                                                    && q.activeTag != null && RPGQuestEngine.hasQuestTag(mate, q.activeTag)
                                                    && (isRep || q.completedTag == null || !RPGQuestEngine.hasQuestTag(mate, q.completedTag))) {
                                                RPGQuestEngine.setInternalScore(mate, internalKey, 1);
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 3. Asociar a cualquier misión activa que el jugador tenga pendiente de entrega o aceptación
                for (QuestDefinition q : QuestConfig.QUESTS) {
                    boolean matches = false;

                    // A) Si la entidad tiene un tag directo que coincide con el ID de misión o npcId
                    for (String entTag : living.getTags()) {
                        if (entTag.equalsIgnoreCase(q.id) || entTag.equalsIgnoreCase(q.npcId) || entTag.equalsIgnoreCase(q.activeTag)) {
                            matches = true;
                            break;
                        }
                    }

                    // B) Si el nombre coincide
                    if (!matches && q.npc != null && !q.npc.isEmpty()) {
                        String qNorm = java.text.Normalizer.normalize(q.npc, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase();
                        String eNorm = java.text.Normalizer.normalize(entityName, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase();
                        String cNorm = java.text.Normalizer.normalize(customName, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase();
                        if ((!eNorm.isEmpty() && (eNorm.contains(qNorm) || qNorm.contains(eNorm)))
                                || (!cNorm.isEmpty() && (cNorm.contains(qNorm) || qNorm.contains(cNorm)))) {
                            matches = true;
                        }
                    }

                    // C) Si el jugador tiene la misión activa y no tenía ningún NPC asignado aún
                    boolean alreadyHasNpc = false;
                    for (String t : RPGQuestEngine.getAllQuestTags(sp)) {
                        if (t.startsWith("rqe_pos_" + q.id + "_")) {
                            alreadyHasNpc = true;
                            break;
                        }
                    }
                    if (!matches && RPGQuestEngine.getAllQuestTags(sp).contains(q.activeTag) && !alreadyHasNpc) {
                        matches = true;
                    }

                    if (matches) {
                        for (String t : new java.util.ArrayList<>(RPGQuestEngine.getAllQuestTags(sp))) {
                            if (t.startsWith("rqe_npc_" + q.id + "_") || t.startsWith("rqe_pos_" + q.id + "_")) {
                                RPGQuestEngine.removeQuestTag(sp, t);
                            }
                        }
                        RPGQuestEngine.addQuestTag(sp, "rqe_npc_" + q.id + "_" + entityUuid);
                        RPGQuestEngine.addQuestTag(sp, "rqe_pos_" + q.id + "_" + posX + "_" + posZ);
                    }
                }
            }
        }
    }

    @SubscribeEvent
    public static void onContainerOpen(net.minecraftforge.event.entity.player.PlayerContainerEvent.Open event) {
        if (!(event.getEntity() instanceof ServerPlayer)) return;
        var menu = event.getContainer();
        if (menu == null) return;

        boolean isIronFurnace = false;
        for (Class<?> c = menu.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            if ("ironfurnaces.container.furnaces.BlockIronFurnaceContainerBase".equals(c.getName())) {
                isIronFurnace = true;
                break;
            }
        }
        if (!isIronFurnace) return;

        for (int i = 0; i < menu.slots.size(); i++) {
            net.minecraft.world.inventory.Slot orig = menu.slots.get(i);
            if (orig == null) continue;
            String cls = orig.getClass().getName();
            if ("ironfurnaces.container.slots.SlotIronFurnace".equals(cls)
                    || "ironfurnaces.container.slots.SlotIronFurnaceOutputFactory".equals(cls)) {
                IronFurnaceSlotWrapper wrapper = new IronFurnaceSlotWrapper(orig);
                wrapper.index = orig.index;
                menu.slots.set(i, wrapper);
            }
        }
    }

    private static class IronFurnaceSlotWrapper extends net.minecraft.world.inventory.Slot {
        private final net.minecraft.world.inventory.Slot orig;
        private ItemStack lastNonEmptySnapshot = ItemStack.EMPTY;
        private boolean usedNormalRemove = false;

        IronFurnaceSlotWrapper(net.minecraft.world.inventory.Slot orig) {
            super(orig.container, orig.getContainerSlot(), orig.x, orig.y);
            this.orig = orig;
        }

        @Override
        public boolean isActive() {
            return orig.isActive();
        }

        @Override
        public boolean mayPlace(ItemStack stack) {
            return orig.mayPlace(stack);
        }

        @Override
        public boolean mayPickup(Player player) {
            return orig.mayPickup(player);
        }

        @Override
        public int getMaxStackSize() {
            return orig.getMaxStackSize();
        }

        @Override
        public int getMaxStackSize(ItemStack stack) {
            return orig.getMaxStackSize(stack);
        }

        @Override
        public boolean hasItem() {
            return orig.hasItem();
        }

        @Override
        public ItemStack getItem() {
            ItemStack cur = orig.getItem();
            if (!cur.isEmpty()) {
                this.lastNonEmptySnapshot = cur.copy();
            }
            return cur;
        }

        @Override
        public void set(ItemStack stack) {
            orig.set(stack);
        }

        @Override
        public void setByPlayer(ItemStack stack) {
            orig.setByPlayer(stack);
        }

        @Override
        public void setChanged() {
            orig.setChanged();
        }

        @Override
        public ItemStack remove(int amount) {
            this.usedNormalRemove = true;
            return orig.remove(amount);
        }

        @Override
        public void onQuickCraft(ItemStack oldStack, ItemStack newStack) {
            orig.onQuickCraft(oldStack, newStack);
        }

        @Override
        public void onTake(Player player, ItemStack stack) {
            boolean wasNormalRemove = this.usedNormalRemove;
            this.usedNormalRemove = false;
            ItemStack snapshot = this.lastNonEmptySnapshot;
            this.lastNonEmptySnapshot = ItemStack.EMPTY;

            orig.onTake(player, stack);

            if (!wasNormalRemove && stack.isEmpty() && !snapshot.isEmpty() && !player.level().isClientSide()) {
                net.minecraftforge.event.ForgeEventFactory.firePlayerSmeltedEvent(player, snapshot);
            }
        }
    }

    @SubscribeEvent
    public static void onItemSmelted(PlayerEvent.ItemSmeltedEvent event) {
        Player player = event.getEntity();
        if (player instanceof ServerPlayer sp) {
            ItemStack stack = event.getSmelting();
            ResourceLocation itemId = ForgeRegistries.ITEMS.getKey(stack.getItem());
            if (itemId != null) {
                incrementQuestTarget(sp, "SMELT", itemId.toString(), stack.getCount());
                incrementQuestTarget(sp, "SMELT", "any", stack.getCount());
                if (stack.getItem().isEdible()) {
                    incrementQuestTarget(sp, "SMELT", "minecraft:bread", stack.getCount());
                }
            }
        }
    }

    private static void incrementQuestTarget(ServerPlayer sp, String type, String target) {
        incrementQuestTarget(sp, type, target, 1);
    }

    private static void incrementQuestTarget(ServerPlayer sp, String type, String target, int amount) {
        boolean shareWithParty = PartyManager.getParty(sp.getUUID()) != null;
        java.util.List<ServerPlayer> recipients = shareWithParty ? PartyManager.getOnlineMembers(sp) : java.util.Collections.singletonList(sp);
        java.util.List<ServerPlayer> validRecipients = new java.util.ArrayList<>(recipients.size());
        java.util.List<Set<String>> recipientTags = new java.util.ArrayList<>(recipients.size());
        for (ServerPlayer targetPlayer : recipients) {
            if (targetPlayer != sp && !targetPlayer.serverLevel().dimension().equals(sp.serverLevel().dimension())) continue;
            validRecipients.add(targetPlayer);
            recipientTags.add(RPGQuestEngine.getAllQuestTags(targetPlayer));
        }
        if (validRecipients.isEmpty()) return;

        Set<ServerPlayer> touched = new java.util.HashSet<>();
        for (int rIdx = 0; rIdx < validRecipients.size(); rIdx++) {
            Set<String> pTags = recipientTags.get(rIdx);
            ServerPlayer targetPlayer = validRecipients.get(rIdx);
            for (String tag : pTags) {
                QuestDefinition q = QuestConfig.QUESTS_BY_ACTIVE_TAG.get(tag);
                if (q == null) continue;
                boolean isRep = "REPEATABLE".equalsIgnoreCase(q.category);
                if (!isRep && q.completedTag != null && pTags.contains(q.completedTag)) continue;
                for (int sIdx = 0; sIdx < q.stages.size(); sIdx++) {
                    QuestDefinition.QuestStage stage = q.stages.get(sIdx);
                    if (type.equalsIgnoreCase(stage.type)) {
                        if ("any".equalsIgnoreCase(stage.target) || target.equalsIgnoreCase(stage.target)) {
                            String internalScoreKey = RPGQuestEngine.getInternalScoreKey(q.id, sIdx, stage.type);
                            var sb = targetPlayer.getServer().getScoreboard();
                            var obj = sb.getObjective(internalScoreKey);
                            if (obj == null) {
                                obj = sb.addObjective(internalScoreKey, net.minecraft.world.scores.criteria.ObjectiveCriteria.DUMMY, net.minecraft.network.chat.Component.literal(internalScoreKey), net.minecraft.world.scores.criteria.ObjectiveCriteria.RenderType.INTEGER);
                            }
                            var score = sb.getOrCreatePlayerScore(targetPlayer.getScoreboardName(), obj);
                            score.add(amount);
                            touched.add(targetPlayer);
                        }
                    }
                }
            }
        }
        for (ServerPlayer p : touched) {
            RPGQuestEngine.syncPlayerAfterDialog(p);
        }
    }

    private static final java.util.Map<java.util.UUID, Long> LAST_SOUND_TIME = new java.util.concurrent.ConcurrentHashMap<>();

    private static void playNpcInteractSound(ServerPlayer sp, LivingEntity living) {
        String entityType = ForgeRegistries.ENTITY_TYPES.getKey(living.getType()).toString().toLowerCase();
        boolean isVillagerNpc = entityType.contains("villager") || entityType.contains("npc");
        if (!isVillagerNpc) return;

        long now = System.currentTimeMillis();
        Long last = LAST_SOUND_TIME.get(sp.getUUID());
        if (last != null && (now - last) < 1400) return;
        LAST_SOUND_TIME.put(sp.getUUID(), now);

        String name = living.getName().getString().toLowerCase();
        String custom = living.getCustomName() != null ? living.getCustomName().getString().toLowerCase() : "";
        String combo = name + " " + custom;

        net.minecraft.sounds.SoundEvent sound = net.minecraft.sounds.SoundEvents.VILLAGER_AMBIENT;
        float pitch = 0.95F + (living.getRandom().nextFloat() * 0.15F);

        if (combo.contains("alquimi") || combo.contains("cleric") || combo.contains("elena") || combo.contains("ocultista")) {
            sound = net.minecraft.sounds.SoundEvents.VILLAGER_WORK_CLERIC;
        } else if (combo.contains("armero") || combo.contains("weapon") || combo.contains("guardia") || combo.contains("centinela")) {
            sound = net.minecraft.sounds.SoundEvents.VILLAGER_WORK_WEAPONSMITH;
        } else if (combo.contains("herrero") || combo.contains("minero") || combo.contains("forja")) {
            sound = net.minecraft.sounds.SoundEvents.VILLAGER_WORK_ARMORER;
        } else if (combo.contains("panader") || combo.contains("horn") || combo.contains("farmer")) {
            sound = net.minecraft.sounds.SoundEvents.VILLAGER_WORK_FARMER;
        } else if (combo.contains("pesca")) {
            sound = net.minecraft.sounds.SoundEvents.VILLAGER_WORK_FISHERMAN;
        } else if (combo.contains("explora") || combo.contains("bioma") || combo.contains("cartograph")) {
            sound = net.minecraft.sounds.SoundEvents.VILLAGER_WORK_CARTOGRAPHER;
        }

        sp.serverLevel().playSound(null, living.getX(), living.getY(), living.getZ(), sound, net.minecraft.sounds.SoundSource.NEUTRAL, 1.0F, pitch);
    }
}

