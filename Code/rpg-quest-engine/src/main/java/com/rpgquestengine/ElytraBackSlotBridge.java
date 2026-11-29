package com.rpgquestengine;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.EventPriority;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;

public class ElytraBackSlotBridge {
    private static final Logger LOGGER = LogManager.getLogger();

    private static boolean initialized = false;
    private static Object chestplateCategory;
    private static Method lootCategoryForItem;
    private static Method affixHelperGetAffixes;
    private static Method affixInstanceAddModifiers;
    private static Method socketHelperGetGems;
    private static Method socketedGemsAddModifiers;
    private static Method socketedGemsOnHurt;

    private static Method curioEventGetStack;
    private static Method curioEventGetSlotContext;
    private static Method curioEventGetUuid;
    private static Method curioEventAddModifier;
    private static Method slotContextIdentifier;
    private static Method apothicCuriosGetEquipped;

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void register() {
        try {
            Class<?> curioEventCls = Class.forName("top.theillusivec4.curios.api.event.CurioAttributeModifierEvent");
            Class<?> slotCtxCls = Class.forName("top.theillusivec4.curios.api.SlotContext");
            Class<?> lootCatCls = Class.forName("dev.shadowsoffire.apotheosis.adventure.loot.LootCategory");
            Class<?> affixHelperCls = Class.forName("dev.shadowsoffire.apotheosis.adventure.affix.AffixHelper");
            Class<?> affixInstCls = Class.forName("dev.shadowsoffire.apotheosis.adventure.affix.AffixInstance");
            Class<?> socketHelperCls = Class.forName("dev.shadowsoffire.apotheosis.adventure.socket.SocketHelper");
            Class<?> socketedGemsCls = Class.forName("dev.shadowsoffire.apotheosis.adventure.socket.SocketedGems");

            Field chestField = lootCatCls.getField("CHESTPLATE");
            chestplateCategory = chestField.get(null);
            lootCategoryForItem = lootCatCls.getMethod("forItem", ItemStack.class);

            affixHelperGetAffixes = affixHelperCls.getMethod("getAffixes", ItemStack.class);
            affixInstanceAddModifiers = affixInstCls.getMethod("addModifiers", EquipmentSlot.class, BiConsumer.class);

            socketHelperGetGems = socketHelperCls.getMethod("getGems", ItemStack.class);
            socketedGemsAddModifiers = socketedGemsCls.getMethod("addModifiers", lootCatCls, EquipmentSlot.class, BiConsumer.class);
            socketedGemsOnHurt = socketedGemsCls.getMethod("onHurt", DamageSource.class, LivingEntity.class, float.class);

            curioEventGetStack = curioEventCls.getMethod("getItemStack");
            curioEventGetSlotContext = curioEventCls.getMethod("getSlotContext");
            curioEventGetUuid = curioEventCls.getMethod("getUuid");
            curioEventAddModifier = curioEventCls.getMethod("addModifier", Attribute.class, AttributeModifier.class);
            slotContextIdentifier = slotCtxCls.getMethod("identifier");

            try {
                Class<?> apothicCuriosCls = Class.forName("daripher.apothiccurios.ApothicCuriosMod");
                apothicCuriosGetEquipped = apothicCuriosCls.getDeclaredMethod("getEquippedCurios", LivingEntity.class);
                apothicCuriosGetEquipped.setAccessible(true);
            } catch (Throwable ignored) {
                apothicCuriosGetEquipped = null;
            }

            initialized = true;

            MinecraftForge.EVENT_BUS.addListener(
                    EventPriority.NORMAL,
                    false,
                    (Class) curioEventCls,
                    event -> onCurioAttributeModifiers((Event) event)
            );
            MinecraftForge.EVENT_BUS.addListener(EventPriority.LOW, false, LivingHurtEvent.class, ElytraBackSlotBridge::onLivingHurt);

            LOGGER.info("[RPGQuestEngine] Elytra Curios Back-Slot Apotheosis Gem/Affix bridge active.");
        } catch (Throwable t) {
            LOGGER.warn("[RPGQuestEngine] Elytra Curios bridge skipped: " + t.getMessage());
        }
    }

    private static void onCurioAttributeModifiers(Event event) {
        if (!initialized) return;
        try {
            ItemStack stack = (ItemStack) curioEventGetStack.invoke(event);
            if (stack == null || stack.isEmpty() || !stack.hasTag()) return;

            Object slotCtx = curioEventGetSlotContext.invoke(event);
            if (slotCtx == null) return;
            String slotId = (String) slotContextIdentifier.invoke(slotCtx);
            if (!"back".equals(slotId)) return;

            Object itemCat = lootCategoryForItem.invoke(null, stack);
            if (itemCat != chestplateCategory) return;

            UUID slotUuid = (UUID) curioEventGetUuid.invoke(event);
            BiConsumer<Attribute, AttributeModifier> consumer = (attr, mod) -> {
                if (attr == null || mod == null) return;
                UUID origId = mod.getId();
                UUID saltedId = slotUuid != null
                        ? new UUID(origId.getMostSignificantBits() ^ slotUuid.getMostSignificantBits(),
                                   origId.getLeastSignificantBits() ^ slotUuid.getLeastSignificantBits())
                        : origId;
                AttributeModifier salted = new AttributeModifier(
                        saltedId,
                        mod.getName() + "_curio_back",
                        mod.getAmount(),
                        mod.getOperation()
                );
                try {
                    curioEventAddModifier.invoke(event, attr, salted);
                } catch (Throwable ignored) {
                }
            };

            Map<?, ?> affixes = (Map<?, ?>) affixHelperGetAffixes.invoke(null, stack);
            if (affixes != null && !affixes.isEmpty()) {
                for (Object affixInst : affixes.values()) {
                    if (affixInst != null) {
                        affixInstanceAddModifiers.invoke(affixInst, EquipmentSlot.CHEST, consumer);
                    }
                }
            }

            Object gems = socketHelperGetGems.invoke(null, stack);
            if (gems != null) {
                socketedGemsAddModifiers.invoke(gems, chestplateCategory, EquipmentSlot.CHEST, consumer);
            }
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings("unchecked")
    private static void onLivingHurt(LivingHurtEvent event) {
        if (!initialized || apothicCuriosGetEquipped == null) return;
        LivingEntity entity = event.getEntity();
        if (entity == null) return;
        try {
            List<ItemStack> equipped = (List<ItemStack>) apothicCuriosGetEquipped.invoke(null, entity);
            if (equipped == null || equipped.isEmpty()) return;

            float amount = event.getAmount();
            DamageSource src = event.getSource();
            boolean changed = false;

            for (ItemStack stack : equipped) {
                if (stack == null || stack.isEmpty() || !stack.hasTag()) continue;
                Object itemCat = lootCategoryForItem.invoke(null, stack);
                if (itemCat != chestplateCategory) continue;

                Object gems = socketHelperGetGems.invoke(null, stack);
                if (gems != null) {
                    float next = (float) socketedGemsOnHurt.invoke(gems, src, entity, amount);
                    if (next != amount) {
                        amount = next;
                        changed = true;
                    }
                }
            }

            if (changed) {
                event.setAmount(amount);
            }
        } catch (Throwable ignored) {
        }
    }
}
