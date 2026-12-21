package dev.tachyonscript.platform.paper.lib;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import dev.tachyonscript.api.natives.ScriptError;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.Consumable;
import io.papermc.paper.datacomponent.item.DamageResistant;
import io.papermc.paper.datacomponent.item.Equippable;
import io.papermc.paper.datacomponent.item.FoodProperties;
import io.papermc.paper.datacomponent.item.UseCooldown;
import io.papermc.paper.potion.SuspiciousEffectEntry;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import io.papermc.paper.registry.keys.tags.DamageTypeTagKeys;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.Keyed;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Tag;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Container;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemRarity;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ArmorMeta;
import org.bukkit.inventory.meta.BannerMeta;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.BookMeta;
import org.bukkit.inventory.meta.BundleMeta;
import org.bukkit.inventory.meta.CompassMeta;
import org.bukkit.inventory.meta.CrossbowMeta;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.FireworkEffectMeta;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.inventory.meta.Repairable;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.inventory.meta.SuspiciousStewMeta;
import org.bukkit.inventory.meta.WritableBookMeta;
import org.bukkit.inventory.meta.trim.ArmorTrim;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionType;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Pattern;

/** Item data beyond {@link Items}: books, heads, potions, banners, fireworks, attributes and Minecraft tags. */
public final class ItemData {

    private static final Pattern TEXTURE_HASH = Pattern.compile("[0-9a-fA-F]{32,64}");
    private static final String TEXTURE_HOST = "textures.minecraft.net/texture/";

    private ItemData() {
    }

    // ------------------------------------------------------------------ meta access

    private static <M, T> T read(ItemStack item, Class<M> type, Function<M, T> getter, T otherwise) {
        ItemMeta meta = item.getItemMeta();
        return type.isInstance(meta) ? getter.apply(type.cast(meta)) : otherwise;
    }

    /** Changes the item's data, or reports that the material has none of this kind ({@code what}). */
    private static <M extends ItemMeta> void edit(ItemStack item, Class<M> type, String what, Consumer<M> action) {
        if (!item.editMeta(type, action)) {
            throw new ScriptError(Texts.keyText(item.getType().getKey()) + " has no " + what + ".");
        }
    }

    private static void edit(ItemStack item, Consumer<ItemMeta> action) {
        edit(item, ItemMeta.class, "item data (it is air)", action);
    }

    private static NamespacedKey key(String text, String what) {
        NamespacedKey key = NamespacedKey.fromString(text.strip().toLowerCase(Locale.ROOT));
        if (key == null) {
            throw new ScriptError("Invalid " + what + " '" + text + "' (expected namespace:path).");
        }
        return key;
    }

    private static <T> List<T> typed(List<Object> values, Class<T> type) {
        return values.stream().map(type::cast).toList();
    }

    // ------------------------------------------------------------------ general

    public static void setMaxStackSize(ItemStack item, int size) {
        if (size < 1 || size > 99) {
            throw new ScriptError("Stack sizes go from 1 to 99, not " + size + ".");
        }
        edit(item, meta -> meta.setMaxStackSize(size));
    }

    public static int maxDamage(ItemStack item) {
        Integer durability = item.getData(DataComponentTypes.MAX_DAMAGE);
        return durability == null ? 0 : durability;
    }

    public static void setMaxDamage(ItemStack item, int damage) {
        edit(item, Damageable.class, "durability", meta -> meta.setMaxDamage(damage <= 0 ? null : damage));
    }

    public static Component itemName(ItemStack item) {
        return read(item, ItemMeta.class, meta -> meta.hasItemName() ? meta.itemName() : null, null);
    }

    public static void setItemName(ItemStack item, Component name) {
        edit(item, meta -> meta.itemName(name));
    }

    public static ItemRarity rarity(ItemStack item) {
        return read(item, ItemMeta.class, meta -> meta.hasRarity() ? meta.getRarity() : null, null);
    }

    public static void setRarity(ItemStack item, ItemRarity rarity) {
        edit(item, meta -> meta.setRarity(rarity));
    }

    public static boolean fireResistant(ItemStack item) {
        return item.hasData(DataComponentTypes.DAMAGE_RESISTANT);
    }

    public static void setFireResistant(ItemStack item, boolean resistant) {
        if (resistant) {
            item.setData(DataComponentTypes.DAMAGE_RESISTANT, 
                    DamageResistant.damageResistant(registry(RegistryKey.DAMAGE_TYPE).getTag(DamageTypeTagKeys.IS_FIRE)));
        } else {
            item.unsetData(DataComponentTypes.DAMAGE_RESISTANT);
        }
    }

    public static boolean glider(ItemStack item) {
        return item.hasData(DataComponentTypes.GLIDER);
    }

    public static void setGlider(ItemStack item, boolean glider) {
        edit(item, meta -> meta.setGlider(glider));
    }

    public static String tooltipStyle(ItemStack item) {
        return read(item, ItemMeta.class, meta -> meta.hasTooltipStyle() ? meta.getTooltipStyle().asString() : null, null);
    }

    public static void setTooltipStyle(ItemStack item, String style) {
        NamespacedKey key = style == null ? null : key(style, "tooltip style");
        edit(item, meta -> meta.setTooltipStyle(key));
    }

    public static void setFood(ItemStack item, int nutrition, double saturation, boolean always) {
        item.setData(DataComponentTypes.FOOD, FoodProperties.food().nutrition(Math.max(0, nutrition))
                .saturation((float) Math.max(0, saturation)).canAlwaysEat(always));
        // Without this component the client never starts eating the item.
        if (!item.hasData(DataComponentTypes.CONSUMABLE)) {
            item.setData(DataComponentTypes.CONSUMABLE, Consumable.consumable());
        }
    }

    public static void setUseCooldown(ItemStack item, long millis, String group) {
        if (millis <= 0) {
            item.unsetData(DataComponentTypes.USE_COOLDOWN);
            return;
        }
        item.setData(DataComponentTypes.USE_COOLDOWN, UseCooldown.useCooldown(millis / 1000f)
                .cooldownGroup(group == null ? null : key(group, "cooldown group")));
    }

    public static void setEquippable(ItemStack item, EquipmentSlot slot, String model) {
        item.setData(DataComponentTypes.EQUIPPABLE, Equippable.equippable(slot)
                .assetId(model == null ? null : key(model, "equipment model")));
    }

    public static String toBase64(ItemStack item) {
        return item.isEmpty() ? "" : Base64.getEncoder().encodeToString(item.serializeAsBytes());
    }

    public static ItemStack fromBase64(String text) {
        try {
            return text.isBlank() ? null : ItemStack.deserializeBytes(Base64.getDecoder().decode(text.strip()));
        } catch (RuntimeException broken) {
            // Paper reports damaged item bytes with several unchecked exceptions; all mean "not an item".
            return null;
        }
    }

    public static int repairCost(ItemStack item) {
        return read(item, Repairable.class, Repairable::getRepairCost, 0);
    }

    public static void setRepairCost(ItemStack item, int cost) {
        edit(item, Repairable.class, "repair cost", meta -> meta.setRepairCost(Math.max(0, cost)));
    }

    // ------------------------------------------------------------------ attributes

    public static void addAttribute(ItemStack item, String id, Attribute attribute, double amount, String operation,
                                    String slot) {
        EquipmentSlotGroup group = EquipmentSlotGroup.getByName(slot.strip().toLowerCase(Locale.ROOT));
        if (group == null) {
            throw new ScriptError("Unknown slot '" + slot + "' (use any, hand, mainhand, offhand, armor, head, chest, legs,"
                    + " feet, body or saddle).");
        }
        NamespacedKey key = key(id, "attribute modifier id");
        AttributeModifier modifier = new AttributeModifier(key, amount,
                Mobs.constant(AttributeModifier.Operation.class, operation, "operation"), group);
        edit(item, meta -> {
            // Bukkit throws when the same id is added twice, so the old one goes first.
            if (meta.getAttributeModifiers(attribute) != null) {
                meta.getAttributeModifiers(attribute).stream().filter(old -> old.getKey().equals(key))
                        .forEach(old -> meta.removeAttributeModifier(attribute, old));
            }
            meta.addAttributeModifier(attribute, modifier);
        });
    }

    public static void removeAttribute(ItemStack item, Attribute attribute) {
        edit(item, meta -> meta.removeAttributeModifier(attribute));
    }

    public static void clearAttributes(ItemStack item) {
        edit(item, meta -> meta.setAttributeModifiers(null));
    }

    // ------------------------------------------------------------------ books

    public static ItemStack book(String title, String author, List<Object> pages) {
        ItemStack book = new ItemStack(Material.WRITTEN_BOOK);
        edit(book, BookMeta.class, "pages", meta -> {
            meta.setTitle(title);
            meta.setAuthor(author);
            meta.pages(typed(pages, Component.class));
        });
        return book;
    }

    public static List<Object> pages(ItemStack item) {
        return switch (item.getItemMeta()) {
            case BookMeta book -> new ArrayList<>(book.pages());
            case WritableBookMeta draft -> new ArrayList<>(draft.getPages().stream().map(Component::text).toList());
            case null, default -> new ArrayList<>();
        };
    }

    public static void setPages(ItemStack item, List<Object> pages) {
        List<Component> lines = typed(pages, Component.class);
        edit(item, WritableBookMeta.class, "pages", meta -> {
            if (meta instanceof BookMeta book) {
                book.pages(lines);
            } else {
                // A book and quill holds plain text only.
                meta.setPages(lines.stream().map(PlainTextComponentSerializer.plainText()::serialize).toList());
            }
        });
    }

    public static String bookTitle(ItemStack item) {
        return read(item, BookMeta.class, BookMeta::getTitle, null);
    }

    public static void setBookTitle(ItemStack item, String title) {
        edit(item, BookMeta.class, "title", meta -> {
            if (!meta.setTitle(title)) {
                throw new ScriptError("A book title has at most 32 characters: '" + title + "'.");
            }
        });
    }

    public static String bookAuthor(ItemStack item) {
        return read(item, BookMeta.class, BookMeta::getAuthor, null);
    }

    public static void setBookAuthor(ItemStack item, String author) {
        edit(item, BookMeta.class, "author", meta -> meta.setAuthor(author));
    }

    public static void openBook(Player player, ItemStack book) {
        if (book.getType() != Material.WRITTEN_BOOK) {
            throw new ScriptError("Only written books can be opened, not " + Texts.keyText(book.getType().getKey()) + ".");
        }
        player.openBook(book);
    }

    // ------------------------------------------------------------------ heads

    public static ItemStack head(String texture) {
        ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        setSkullTexture(head, texture);
        return head;
    }

    public static String skullTexture(ItemStack item) {
        PlayerProfile profile = read(item, SkullMeta.class, SkullMeta::getPlayerProfile, null);
        return profile == null ? null : texture(profile.getProperties());
    }

    public static void setSkullTexture(ItemStack item, String texture) {
        PlayerProfile profile = texture == null ? null : profile(texture);
        edit(item, SkullMeta.class, "skin texture", meta -> meta.setPlayerProfile(profile));
    }

    static String texture(Collection<ProfileProperty> properties) {
        return properties.stream().filter(property -> property.getName().equals("textures"))
                .map(ProfileProperty::getValue).findFirst().orElse(null);
    }

    static PlayerProfile profile(String texture) {
        String value = textureValue(texture.strip());
        // The id follows from the texture, so heads with the same texture stack.
        PlayerProfile profile = Bukkit.createProfile(UUID.nameUUIDFromBytes(value.getBytes(StandardCharsets.UTF_8)));
        profile.setProperty(new ProfileProperty("textures", value));
        return profile;
    }

    /** The base64 property value for a base64 value, a texture address or a texture hash. */
    static String textureValue(String texture) {
        int host = texture.indexOf(TEXTURE_HOST);
        String hash = host < 0 ? texture : texture.substring(host + TEXTURE_HOST.length());
        if (TEXTURE_HASH.matcher(hash).matches()) {
            String json = "{\"textures\":{\"SKIN\":{\"url\":\"http://" + TEXTURE_HOST + hash.toLowerCase(Locale.ROOT) + "\"}}}";
            return Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8));
        }
        try {
            if (new String(Base64.getDecoder().decode(texture), StandardCharsets.UTF_8).contains(TEXTURE_HOST)) {
                return texture;
            }
        } catch (IllegalArgumentException notBase64) {
            // Falls through to the error below, which lists the accepted forms.
        }
        throw new ScriptError("Not a skin texture: use a base64 value, a textures.minecraft.net address or its hash.");
    }

    // ------------------------------------------------------------------ potions

    public static PotionType potionType(ItemStack item) {
        return read(item, PotionMeta.class, PotionMeta::getBasePotionType, null);
    }

    public static void setPotionType(ItemStack item, PotionType type) {
        edit(item, PotionMeta.class, "potion", meta -> meta.setBasePotionType(type));
    }

    public static List<Object> potionEffects(ItemStack item) {
        return switch (item.getItemMeta()) {
            case PotionMeta potion -> new ArrayList<>(potion.getCustomEffects());
            case SuspiciousStewMeta stew -> new ArrayList<>(stew.getCustomEffects());
            case null, default -> new ArrayList<>();
        };
    }

    public static void setPotionEffects(ItemStack item, List<Object> effects) {
        List<PotionEffect> added = typed(effects, PotionEffect.class);
        edit(item, meta -> {
            switch (meta) {
                case PotionMeta potion -> {
                    potion.clearCustomEffects();
                    added.forEach(effect -> potion.addCustomEffect(effect, true));
                }
                case SuspiciousStewMeta stew -> {
                    stew.clearCustomEffects();
                    added.forEach(effect -> stew.addCustomEffect(SuspiciousEffectEntry.create(effect.getType(),
                            effect.getDuration()), true));
                }
                default -> throw new ScriptError(Texts.keyText(item.getType().getKey()) + " holds no potion effects.");
            }
        });
    }

    // ------------------------------------------------------------------ banners

    public static List<Object> patterns(ItemStack item) {
        return new ArrayList<>(read(item, BannerMeta.class, BannerMeta::getPatterns, List.of()));
    }

    public static void setPatterns(ItemStack item, List<Object> patterns) {
        edit(item, BannerMeta.class, "banner patterns",
                meta -> meta.setPatterns(typed(patterns, org.bukkit.block.banner.Pattern.class)));
    }

    // ------------------------------------------------------------------ fireworks

    public static FireworkEffect fireworkEffect(String shape, List<Object> colors, List<Object> fades, boolean flicker,
                                                boolean trail) {
        if (colors.isEmpty()) {
            throw new ScriptError("A firework effect needs at least one color.");
        }
        return FireworkEffect.builder().with(Mobs.constant(FireworkEffect.Type.class, shape, "firework shape"))
                .withColor(typed(colors, Color.class)).withFade(typed(fades, Color.class)).flicker(flicker).trail(trail).build();
    }

    public static List<Object> fireworkEffects(ItemStack item) {
        return switch (item.getItemMeta()) {
            case FireworkMeta rocket -> new ArrayList<>(rocket.getEffects());
            case FireworkEffectMeta star when star.hasEffect() -> new ArrayList<>(List.of(star.getEffect()));
            case null, default -> new ArrayList<>();
        };
    }

    public static void setFireworkEffects(ItemStack item, List<Object> effects) {
        List<FireworkEffect> added = typed(effects, FireworkEffect.class);
        edit(item, meta -> {
            switch (meta) {
                case FireworkMeta rocket -> {
                    rocket.clearEffects();
                    rocket.addEffects(added);
                }
                case FireworkEffectMeta star -> {
                    if (added.size() > 1) {
                        throw new ScriptError("A firework star holds one effect, not " + added.size() + ".");
                    }
                    star.setEffect(added.isEmpty() ? null : added.getFirst());
                }
                default -> throw new ScriptError(Texts.keyText(item.getType().getKey()) + " holds no firework effects.");
            }
        });
    }

    public static int fireworkPower(ItemStack item) {
        return read(item, FireworkMeta.class, meta -> meta.hasPower() ? meta.getPower() : 0, 0);
    }

    public static void setFireworkPower(ItemStack item, int power) {
        edit(item, FireworkMeta.class, "flight power", meta -> meta.setPower(Math.clamp(power, 0, 255)));
    }

    public static Firework launchFirework(Location location, List<Object> effects, int power) {
        ItemStack rocket = new ItemStack(Material.FIREWORK_ROCKET);
        setFireworkEffects(rocket, effects);
        setFireworkPower(rocket, power);
        // Set before the entity enters the world: the server picks the flight time on spawn.
        return Worlds.world(location).spawn(location, Firework.class, firework -> firework.setItem(rocket));
    }

    // ------------------------------------------------------------------ trims, compasses, containers

    private static String trimKey(ItemStack item, Function<ArmorTrim, String> part) {
        return read(item, ArmorMeta.class, meta -> meta.hasTrim() ? part.apply(meta.getTrim()) : null, null);
    }

    public static String trimPattern(ItemStack item) {
        return trimKey(item, trim -> registry(RegistryKey.TRIM_PATTERN).getKeyOrThrow(trim.getPattern()).asString());
    }

    public static String trimMaterial(ItemStack item) {
        return trimKey(item, trim -> registry(RegistryKey.TRIM_MATERIAL).getKeyOrThrow(trim.getMaterial()).asString());
    }

    public static void setTrim(ItemStack item, String pattern, String material) {
        ArmorTrim trim = new ArmorTrim(required(RegistryKey.TRIM_MATERIAL, material, "trim material"),
                required(RegistryKey.TRIM_PATTERN, pattern, "trim pattern"));
        edit(item, ArmorMeta.class, "armor trim", meta -> meta.setTrim(trim));
    }

    public static void removeTrim(ItemStack item) {
        edit(item, ArmorMeta.class, "armor trim", meta -> meta.setTrim(null));
    }

    public static Location lodestone(ItemStack item) {
        return read(item, CompassMeta.class, CompassMeta::getLodestone, null);
    }

    public static void setLodestone(ItemStack item, Location location) {
        edit(item, CompassMeta.class, "compass target", meta -> {
            if (location == null) {
                meta.clearLodestone();
            } else {
                meta.setLodestone(location);
                // A tracked compass loses its target when no lodestone block stands there.
                meta.setLodestoneTracked(false);
            }
        });
    }

    public static List<Object> contents(ItemStack item) {
        return switch (item.getItemMeta()) {
            case BundleMeta bundle -> new ArrayList<>(bundle.getItems());
            case CrossbowMeta crossbow -> new ArrayList<>(crossbow.getChargedProjectiles());
            case BlockStateMeta block when block.getBlockState() instanceof Container container ->
                    Items.contents(container.getInventory());
            case null, default -> new ArrayList<>();
        };
    }

    public static void setContents(ItemStack item, List<Object> items) {
        List<ItemStack> stacks = typed(items, ItemStack.class);
        edit(item, meta -> {
            switch (meta) {
                case BundleMeta bundle -> bundle.setItems(stacks);
                case CrossbowMeta crossbow -> crossbow.setChargedProjectiles(stacks);
                case BlockStateMeta block when block.getBlockState() instanceof Container container -> {
                    Items.setContents(container.getInventory(), items);
                    block.setBlockState(container);
                }
                default -> throw new ScriptError(Texts.keyText(item.getType().getKey()) + " holds no items.");
            }
        });
    }

    // ------------------------------------------------------------------ registries and tags

    private static <T extends Keyed> Registry<T> registry(RegistryKey<T> key) {
        return RegistryAccess.registryAccess().getRegistry(key);
    }

    /** The registry value with a key ({@code name} or {@code namespace:name}), or null. */
    public static <T extends Keyed> T find(RegistryKey<T> key, String name) {
        NamespacedKey id = NamespacedKey.fromString(name.strip().toLowerCase(Locale.ROOT));
        return id == null ? null : registry(key).get(id);
    }

    static <T extends Keyed> T required(RegistryKey<T> key, String name, String what) {
        T value = find(key, name);
        if (value == null) {
            throw new ScriptError("Unknown " + what + " '" + name + "'.");
        }
        return value;
    }

    public static List<Object> all(RegistryKey<? extends Keyed> key) {
        return new ArrayList<>(registry(key).stream().toList());
    }

    private static <T extends Keyed> boolean isTagged(String registry, T value, String tag, Class<T> type) {
        NamespacedKey id = NamespacedKey.fromString(tag.strip().toLowerCase(Locale.ROOT));
        Tag<T> found = id == null ? null : Bukkit.getTag(registry, id, type);
        return found != null && found.isTagged(value);
    }

    public static boolean isTagged(Material material, String tag) {
        return isTagged(Tag.REGISTRY_BLOCKS, material, tag, Material.class)
                || isTagged(Tag.REGISTRY_ITEMS, material, tag, Material.class);
    }

    public static boolean isTagged(EntityType entity, String tag) {
        return isTagged(Tag.REGISTRY_ENTITY_TYPES, entity, tag, EntityType.class);
    }

    public static List<Object> tags(Material material) {
        Set<Object> keys = new TreeSet<>();
        for (String registry : List.of(Tag.REGISTRY_BLOCKS, Tag.REGISTRY_ITEMS)) {
            for (Tag<Material> tag : Bukkit.getTags(registry, Material.class)) {
                if (tag.isTagged(material)) {
                    keys.add(tag.getKey().asString());
                }
            }
        }
        return new ArrayList<>(keys);
    }

    public static List<Object> tagged(String tag) {
        NamespacedKey id = NamespacedKey.fromString(tag.strip().toLowerCase(Locale.ROOT));
        Set<Object> materials = new LinkedHashSet<>();
        if (id != null) {
            for (String registry : List.of(Tag.REGISTRY_BLOCKS, Tag.REGISTRY_ITEMS)) {
                Tag<Material> found = Bukkit.getTag(registry, id, Material.class);
                if (found != null) {
                    materials.addAll(found.getValues());
                }
            }
        }
        return new ArrayList<>(materials);
    }
}
