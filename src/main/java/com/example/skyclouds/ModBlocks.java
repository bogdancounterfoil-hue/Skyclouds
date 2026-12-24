package com.example.skyclouds;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.function.Supplier;

/** Блоки мода: анемометр, детектор торнадо, сирена і комп'ютер прогнозу. */
public final class ModBlocks {
    private ModBlocks() {}

    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(SkyCloudsMod.MOD_ID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(SkyCloudsMod.MOD_ID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(BuiltInRegistries.BLOCK_ENTITY_TYPE, SkyCloudsMod.MOD_ID);

    public static final DeferredRegister<SoundEvent> SOUNDS =
            DeferredRegister.create(BuiltInRegistries.SOUND_EVENT, SkyCloudsMod.MOD_ID);
    public static final Supplier<SoundEvent> SIREN_SOUND = SOUNDS.register("siren",
            () -> SoundEvent.createVariableRangeEvent(
                    ResourceLocation.fromNamespaceAndPath(SkyCloudsMod.MOD_ID, "siren")));
    public static final Supplier<SoundEvent> HAIL_SOUND = SOUNDS.register("hail_hit",
            () -> SoundEvent.createVariableRangeEvent(
                    ResourceLocation.fromNamespaceAndPath(SkyCloudsMod.MOD_ID, "hail_hit")));
    public static final Supplier<SoundEvent> WIND_HOWL_SOUND = SOUNDS.register("wind_howl",
            () -> SoundEvent.createVariableRangeEvent(
                    ResourceLocation.fromNamespaceAndPath(SkyCloudsMod.MOD_ID, "wind_howl")));
    public static final Supplier<SoundEvent> CREAK_SOUND = SOUNDS.register("creak",
            () -> SoundEvent.createVariableRangeEvent(
                    ResourceLocation.fromNamespaceAndPath(SkyCloudsMod.MOD_ID, "creak")));
    public static final Supplier<SoundEvent> RAIN_HARD_SOUND = SOUNDS.register("rain_hard",
            () -> SoundEvent.createVariableRangeEvent(
                    ResourceLocation.fromNamespaceAndPath(SkyCloudsMod.MOD_ID, "rain_hard")));

    public static final DeferredBlock<AnemometerBlock> ANEMOMETER = BLOCKS.register("anemometer",
            () -> new AnemometerBlock(BlockBehaviour.Properties.of().strength(1.5f).sound(SoundType.METAL).noOcclusion()));
    public static final DeferredBlock<TornadoDetectorBlock> DETECTOR = BLOCKS.register("tornado_detector",
            () -> new TornadoDetectorBlock(BlockBehaviour.Properties.of().strength(2.0f).sound(SoundType.METAL)));
    public static final DeferredBlock<ForecastBlock> FORECAST = BLOCKS.register("forecast_computer",
            () -> new ForecastBlock(BlockBehaviour.Properties.of().strength(2.0f).sound(SoundType.METAL)));
    public static final DeferredBlock<RadarBlock> RADAR = BLOCKS.register("radar",
            () -> new RadarBlock(BlockBehaviour.Properties.of().strength(2.0f).sound(SoundType.METAL)));
    public static final DeferredBlock<ConditionerBlock> CONDITIONER = BLOCKS.register("conditioner",
            () -> new ConditionerBlock(BlockBehaviour.Properties.of().strength(3.0f).sound(SoundType.METAL)));
    public static final DeferredBlock<SirenBlock> SIREN = BLOCKS.register("siren",
            () -> new SirenBlock(BlockBehaviour.Properties.of().strength(2.0f).sound(SoundType.METAL)));

    public static final net.neoforged.neoforge.registries.DeferredItem<CalendarItem> CALENDAR = ITEMS.register("calendar",
            () -> new CalendarItem(new net.minecraft.world.item.Item.Properties().stacksTo(1)));

    static {
        ITEMS.registerSimpleBlockItem(ANEMOMETER);
        ITEMS.registerSimpleBlockItem(DETECTOR);
        ITEMS.registerSimpleBlockItem(SIREN);
        ITEMS.registerSimpleBlockItem(FORECAST);
        ITEMS.registerSimpleBlockItem(RADAR);
        ITEMS.registerSimpleBlockItem(CONDITIONER);
    }

    public static final Supplier<BlockEntityType<AnemometerBlockEntity>> ANEMOMETER_BE = BLOCK_ENTITIES.register(
            "anemometer", () -> BlockEntityType.Builder.of(AnemometerBlockEntity::new, ANEMOMETER.get()).build(null));
    public static final Supplier<BlockEntityType<DetectorBlockEntity>> DETECTOR_BE = BLOCK_ENTITIES.register(
            "tornado_detector", () -> BlockEntityType.Builder.of(DetectorBlockEntity::new, DETECTOR.get()).build(null));
    public static final Supplier<BlockEntityType<RadarBlockEntity>> RADAR_BE = BLOCK_ENTITIES.register(
            "radar", () -> BlockEntityType.Builder.of(RadarBlockEntity::new, RADAR.get()).build(null));
    public static final Supplier<BlockEntityType<SirenBlockEntity>> SIREN_BE = BLOCK_ENTITIES.register(
            "siren", () -> BlockEntityType.Builder.of(SirenBlockEntity::new, SIREN.get()).build(null));

    public static void register(IEventBus bus) {
        BLOCKS.register(bus);
        ITEMS.register(bus);
        BLOCK_ENTITIES.register(bus);
        SOUNDS.register(bus);
        bus.addListener(ModBlocks::addCreative);
    }

    private static void addCreative(BuildCreativeModeTabContentsEvent e) {
        if (e.getTabKey() == CreativeModeTabs.FUNCTIONAL_BLOCKS) {
            e.accept(ANEMOMETER.get());
            e.accept(DETECTOR.get());
            e.accept(SIREN.get());
            e.accept(FORECAST.get());
            e.accept(RADAR.get());
            e.accept(CONDITIONER.get());
        }
        if (e.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) {
            e.accept(CALENDAR.get());
        }
    }
}
