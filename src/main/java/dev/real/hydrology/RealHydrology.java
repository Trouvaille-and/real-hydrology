package dev.real.hydrology;

import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.minecraft.world.item.BlockItem;

@Mod(RealHydrology.ID)
public final class RealHydrology {
    public static final String ID = "real_hydrology";
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(ID);
    public static final DeferredBlock<RainCollector> COLLECTOR =
            BLOCKS.registerBlock("rain_collector", RainCollector::new,
                    BlockBehaviour.Properties.of().strength(2).requiresCorrectToolForDrops().randomTicks().noOcclusion());
    private static final DeferredItem<BlockItem> COLLECTOR_ITEM =
            ITEMS.registerSimpleBlockItem("rain_collector", COLLECTOR);
    private static final DeferredItem<Hygrometer> HYGROMETER =
            ITEMS.registerItem("hygrometer", Hygrometer::new, new Item.Properties().stacksTo(1));
    private static final DeferredItem<WaterJar> WATER_JAR =
            ITEMS.registerItem("water_jar", WaterJar::new, new Item.Properties().stacksTo(1));

    public RealHydrology(IEventBus modBus) {
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        modBus.addListener(this::fillTab);
        HydrologyEvents.register();
    }

    private void fillTab(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) {
            event.accept(HYGROMETER);
            event.accept(COLLECTOR_ITEM);
            event.accept(WATER_JAR);
        }
    }
}
