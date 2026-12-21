package dev.tachyonscript.platform.paper.lib;

import dev.tachyonscript.api.natives.ScriptError;
import dev.tachyonscript.platform.paper.PaperContext;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.inventory.BlastingRecipe;
import org.bukkit.inventory.CampfireRecipe;
import org.bukkit.inventory.FurnaceRecipe;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.ShapelessRecipe;
import org.bukkit.inventory.SmithingTransformRecipe;
import org.bukkit.inventory.SmokingRecipe;
import org.bukkit.inventory.StonecuttingRecipe;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Recipes added by scripts; each belongs to the script that added it. */
public final class Recipes {

    /** Who added each recipe last. A reloaded script adds its recipes before the old copy releases its own. */
    private static final Map<NamespacedKey, Object> OWNERS = new ConcurrentHashMap<>();

    private Recipes() {
    }

    public static NamespacedKey key(String id) {
        NamespacedKey key = NamespacedKey.fromString(id.strip().toLowerCase(Locale.ROOT));
        if (key == null) {
            throw new ScriptError("Invalid recipe id '" + id + "' (expected namespace:name).");
        }
        return key;
    }

    private static void add(PaperContext context, NamespacedKey key, Recipe recipe) {
        context.global(() -> {
            Bukkit.removeRecipe(key);
            if (!Bukkit.addRecipe(recipe)) {
                throw new ScriptError("The server did not accept the recipe " + key.asString() + ".");
            }
        });
        Object owner = new Object();
        OWNERS.put(key, owner);
        context.own(owner, released -> {
            if (OWNERS.remove(key, released)) {
                context.global(() -> Bukkit.removeRecipe(key));
            }
        });
    }

    private static RecipeChoice choice(Object ingredient) {
        return switch (ingredient) {
            case Material material -> new RecipeChoice.MaterialChoice(material);
            case ItemStack item -> RecipeChoice.exactChoice(item);
            case String tag -> new RecipeChoice.MaterialChoice(tag(tag));
            case List<?> choices when !choices.isEmpty() && choices.stream().allMatch(Material.class::isInstance) ->
                    new RecipeChoice.MaterialChoice(choices.stream().map(Material.class::cast).toList());
            case List<?> choices when !choices.isEmpty() && choices.stream().allMatch(ItemStack.class::isInstance) ->
                    RecipeChoice.exactChoice(choices.stream().map(ItemStack.class::cast).toList());
            case null, default -> throw new ScriptError("An ingredient is a Material, an ItemStack, a tag such as \"#planks\""
                    + " or a list of Materials or ItemStacks.");
        };
    }

    private static Tag<Material> tag(String name) {
        NamespacedKey key = name.startsWith("#") ? NamespacedKey.fromString(name.substring(1)) : null;
        Tag<Material> tag = key == null ? null : Bukkit.getTag(Tag.REGISTRY_ITEMS, key, Material.class);
        if (tag == null) {
            throw new ScriptError("Unknown item tag '" + name + "' (expected a tag like #planks).");
        }
        return tag;
    }

    public static void shaped(PaperContext context, String id, ItemStack result, List<Object> shape,
                              Map<Object, Object> ingredients) {
        NamespacedKey key = key(id);
        List<String> rows = Feedback.strings(shape);
        int width = rows.isEmpty() ? 0 : rows.getFirst().length();
        if (width < 1 || width > 3 || rows.size() > 3 || rows.stream().anyMatch(row -> row.length() != width)) {
            throw new ScriptError("A recipe shape has one to three rows of the same length, one to three characters each.");
        }
        ShapedRecipe recipe = new ShapedRecipe(key, result).shape(rows.toArray(String[]::new));
        String used = String.join("", rows);
        ingredients.forEach((letter, ingredient) -> {
            String symbol = (String) letter;
            if (symbol.length() != 1 || symbol.equals(" ") || !used.contains(symbol)) {
                throw new ScriptError("The ingredient '" + symbol + "' is not a character of the recipe's shape.");
            }
            recipe.setIngredient(symbol.charAt(0), choice(ingredient));
        });
        for (char symbol : used.toCharArray()) {
            if (symbol != ' ' && !ingredients.containsKey(String.valueOf(symbol))) {
                throw new ScriptError("The recipe has no ingredient for '" + symbol + "'.");
            }
        }
        add(context, key, recipe);
    }

    public static void shapeless(PaperContext context, String id, ItemStack result, List<Object> ingredients) {
        NamespacedKey key = key(id);
        if (ingredients.isEmpty() || ingredients.size() > 9) {
            throw new ScriptError("A shapeless recipe takes one to nine ingredients, not " + ingredients.size() + ".");
        }
        ShapelessRecipe recipe = new ShapelessRecipe(key, result);
        ingredients.forEach(ingredient -> recipe.addIngredient(choice(ingredient)));
        add(context, key, recipe);
    }

    public static void cooking(PaperContext context, String kind, String id, ItemStack result, Object input, double exp,
                               long millis) {
        NamespacedKey key = key(id);
        RecipeChoice choice = choice(input);
        int ticks = Math.max(1, Ticks.of(millis));
        add(context, key, switch (kind.strip().toLowerCase(Locale.ROOT)) {
            case "furnace" -> new FurnaceRecipe(key, result, choice, (float) exp, ticks);
            case "blast_furnace" -> new BlastingRecipe(key, result, choice, (float) exp, ticks);
            case "smoker" -> new SmokingRecipe(key, result, choice, (float) exp, ticks);
            case "campfire" -> new CampfireRecipe(key, result, choice, (float) exp, ticks);
            default -> throw new ScriptError("Unknown kind of cooking '" + kind
                    + "' (use furnace, blast_furnace, smoker or campfire).");
        });
    }

    public static void stonecutting(PaperContext context, String id, ItemStack result, Object input) {
        NamespacedKey key = key(id);
        add(context, key, new StonecuttingRecipe(key, result, choice(input)));
    }

    public static void smithing(PaperContext context, String id, ItemStack result, Object template, Object base,
                                Object addition) {
        NamespacedKey key = key(id);
        add(context, key, new SmithingTransformRecipe(key, result, choice(template), choice(base), choice(addition), true));
    }

    public static void remove(PaperContext context, String id) {
        NamespacedKey key = key(id);
        OWNERS.remove(key);
        context.global(() -> Bukkit.removeRecipe(key));
    }
}
