package com.bom;

import net.fabricmc.api.ModInitializer;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.fabricmc.fabric.api.biome.v1.BiomeSelectors;
import net.fabricmc.fabric.api.biome.v1.BiomeModifications;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;

public class BomMod implements ModInitializer {
    static Block contaminatedSoil;

    @Override
    public void onInitialize() {
        Identifier id = Identifier.fromNamespaceAndPath("bom", "atomic_bomb");
        ResourceKey<Block> blockKey = ResourceKey.create(Registries.BLOCK, id);
        ResourceKey<Item> itemKey = ResourceKey.create(Registries.ITEM, id);

        Block block = Registry.register(BuiltInRegistries.BLOCK, blockKey,
                new NukeBlock(BlockBehaviour.Properties.of().setId(blockKey).strength(2.0f).noOcclusion()));
        Item item = Registry.register(BuiltInRegistries.ITEM, itemKey,
                new BlockItem(block, new Item.Properties().setId(itemKey).useBlockDescriptionPrefix()));

        Identifier soilId = Identifier.fromNamespaceAndPath("bom", "contaminated_soil");
        ResourceKey<Block> soilKey = ResourceKey.create(Registries.BLOCK, soilId);
        ResourceKey<Item> soilItemKey = ResourceKey.create(Registries.ITEM, soilId);
        contaminatedSoil = Registry.register(BuiltInRegistries.BLOCK, soilKey,
                new ContaminatedBlock(BlockBehaviour.Properties.of().setId(soilKey)
                        .strength(0.8f).lightLevel(state -> 6)));
        Item soilItem = Registry.register(BuiltInRegistries.ITEM, soilItemKey,
                new BlockItem(contaminatedSoil, new Item.Properties().setId(soilItemKey).useBlockDescriptionPrefix()));

        Block ore = block("uranium_ore", 3.0f);
        Item oreItem = item("uranium_ore", ore);
        Item rawUranium = item("raw_uranium", null);
        Item uraniumIngot = item("uranium_ingot", null);
        Item bombCore = item("bomb_core", null);

        // Quặng uranium sinh ra dưới lòng đất Overworld (chỉ ở vùng đất mới)
        BiomeModifications.addFeature(BiomeSelectors.foundInOverworld(), GenerationStep.Decoration.UNDERGROUND_ORES,
                ResourceKey.create(Registries.PLACED_FEATURE, Identifier.fromNamespaceAndPath("bom", "uranium_ore")));

        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.REDSTONE_BLOCKS)
                .register(entries -> {
                    entries.accept(item);
                    entries.accept(soilItem);
                    entries.accept(oreItem);
                    entries.accept(rawUranium);
                    entries.accept(uraniumIngot);
                    entries.accept(bombCore);
                });

        ServerTickEvents.END_SERVER_TICK.register(server -> Blast.tickAll());
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> Blast.clear());
    }

    private static Block block(String name, float strength) {
        ResourceKey<Block> key = ResourceKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath("bom", name));
        return Registry.register(BuiltInRegistries.BLOCK, key,
                new Block(BlockBehaviour.Properties.of().setId(key).strength(strength).requiresCorrectToolForDrops()));
    }

    /** block == null thì là vật phẩm thường. */
    private static Item item(String name, Block block) {
        ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath("bom", name));
        Item.Properties props = new Item.Properties().setId(key);
        return Registry.register(BuiltInRegistries.ITEM, key,
                block == null ? new Item(props) : new BlockItem(block, props.useBlockDescriptionPrefix()));
    }
}
