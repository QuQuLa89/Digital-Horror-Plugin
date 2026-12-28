package com.ququla89.digitalhorror

import com.comphenix.protocol.ProtocolManager
import com.ququla89.digitalhorror.config.ConfigManager
import com.ququla89.digitalhorror.feature.AudioAnomalyFeature
import com.ququla89.digitalhorror.feature.HallucinationFeature
import com.ququla89.digitalhorror.feature.TabGlitchFeature
import com.ququla89.digitalhorror.feature.UnseenWatcherFeature
import com.ququla89.digitalhorror.util.MathUtil
import net.kyori.adventure.text.Component
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Sound
import org.bukkit.SoundCategory
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.Player
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory
import org.bukkit.inventory.meta.ItemMeta
import org.bukkit.plugin.java.JavaPlugin
import org.bukkit.potion.PotionEffect
import org.bukkit.scheduler.BukkitScheduler
import org.bukkit.scheduler.BukkitTask
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyFloat
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockStatic
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.util.EnumSet
import java.util.UUID
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal enum class DummyPlayerInfoAction {
    ADD_PLAYER,
    INITIALIZE_CHAT,
    UPDATE_GAME_MODE,
    UPDATE_LISTED,
    UPDATE_LATENCY,
    UPDATE_DISPLAY_NAME,
}

class BugfixRegressionTest {

    private fun createSettings(overrides: YamlConfiguration.() -> Unit = {}) =
        ConfigManager(mock(JavaPlugin::class.java)).also { manager ->
            val pluginField = ConfigManager::class.java.getDeclaredField("plugin").apply { isAccessible = true }
            val plugin = pluginField.get(manager) as JavaPlugin
            val config = YamlConfiguration().apply(overrides)
            `when`(plugin.config).thenReturn(config)
            manager.load()
        }.settings

    private fun setEnabled(target: Any, value: Boolean) {
        target.javaClass.getDeclaredField("isEnabled").apply { isAccessible = true }.set(target, value)
    }

    private fun mockBlock(material: Material): Block = mock(Block::class.java).also {
        `when`(it.type).thenReturn(material)
    }

    private fun mockBlockMaterial(name: String, hardness: Float): Material = mock(Material::class.java).also {
        `when`(it.name).thenReturn(name)
        `when`(it.hardness).thenReturn(hardness)
    }

    @Test
    fun `glass break sound skips fragile blocks glass blocks and honors cooldown`() {
        val plugin = mock(JavaPlugin::class.java)
        val settings = createSettings {
            set("audio-anomaly.glass-break.chance", 1.0)
            set("audio-anomaly.glass-break.min-block-hardness", 0.5)
            set("audio-anomaly.glass-break.cooldown-ticks", 600L)
        }
        val feature = AudioAnomalyFeature(plugin, settings.audioAnomaly)
        setEnabled(feature, true)

        val world = mock(World::class.java)
        val player = mock(Player::class.java)
        val playerLocation = Location(world, 0.0, 64.0, 0.0)
        `when`(player.uniqueId).thenReturn(UUID.randomUUID())
        `when`(player.location).thenReturn(playerLocation)

        val grass = mockBlockMaterial("SHORT_GRASS", 0.0f)
        val leaves = mockBlockMaterial("OAK_LEAVES", 0.2f)
        val bedrock = mockBlockMaterial("BEDROCK", -1.0f)
        val stainedGlass = mockBlockMaterial("WHITE_STAINED_GLASS", 0.3f)
        val stone = mockBlockMaterial("STONE", 1.5f)

        feature.onBlockBreak(BlockBreakEvent(mockBlock(grass), player))
        feature.onBlockBreak(BlockBreakEvent(mockBlock(leaves), player))
        feature.onBlockBreak(BlockBreakEvent(mockBlock(bedrock), player))
        feature.onBlockBreak(BlockBreakEvent(mockBlock(Material.GLASS), player))
        feature.onBlockBreak(BlockBreakEvent(mockBlock(stainedGlass), player))

        verify(player, never()).playSound(
            any(Location::class.java),
            any(Sound::class.java),
            any(SoundCategory::class.java),
            anyFloat(),
            anyFloat(),
        )

        feature.onBlockBreak(BlockBreakEvent(mockBlock(stone), player))
        feature.onBlockBreak(BlockBreakEvent(mockBlock(stone), player))

        verify(player, times(1)).playSound(
            eq(playerLocation),
            eq(Sound.BLOCK_GLASS_BREAK),
            eq(SoundCategory.BLOCKS),
            eq(settings.audioAnomaly.glassBreak.volume),
            eq(settings.audioAnomaly.glassBreak.pitch),
        )
    }

    @Test
    fun `glass break sound allows consecutive triggers when cooldown is zero`() {
        val plugin = mock(JavaPlugin::class.java)
        val settings = createSettings {
            set("audio-anomaly.glass-break.chance", 1.0)
            set("audio-anomaly.glass-break.min-block-hardness", 0.5)
            set("audio-anomaly.glass-break.cooldown-ticks", 0L)
        }
        val feature = AudioAnomalyFeature(plugin, settings.audioAnomaly)
        setEnabled(feature, true)

        val world = mock(World::class.java)
        val player = mock(Player::class.java)
        val playerLocation = Location(world, 0.0, 64.0, 0.0)
        `when`(player.uniqueId).thenReturn(UUID.randomUUID())
        `when`(player.location).thenReturn(playerLocation)

        val stone = mockBlockMaterial("STONE", 1.5f)
        feature.onBlockBreak(BlockBreakEvent(mockBlock(stone), player))
        feature.onBlockBreak(BlockBreakEvent(mockBlock(stone), player))

        verify(player, times(2)).playSound(
            eq(playerLocation),
            eq(Sound.BLOCK_GLASS_BREAK),
            eq(SoundCategory.BLOCKS),
            eq(settings.audioAnomaly.glassBreak.volume),
            eq(settings.audioAnomaly.glassBreak.pitch),
        )
    }

    @Test
    fun `findAdjacentSolidSource ignores unloaded neighbor chunks`() {
        val plugin = mock(JavaPlugin::class.java)
        val settings = createSettings()
        val feature = AudioAnomalyFeature(plugin, settings.audioAnomaly)
        val world = mock(World::class.java)
        `when`(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(false)

        val current = Location(world, 0.5, 64.5, 0.5)
        val method = AudioAnomalyFeature::class.java.getDeclaredMethod(
            "findAdjacentSolidSource",
            Location::class.java,
        ).apply { isAccessible = true }

        val result = method.invoke(feature, current) as Location
        assertEquals(current, result)
        verify(world, never()).getBlockAt(anyInt(), anyInt(), anyInt())
        verify(world, never()).getChunkAt(anyInt(), anyInt())
    }

    @Test
    fun `tab glitch add player actions include update listed and display fields`() {
        val feature = TabGlitchFeature(
            mock(JavaPlugin::class.java),
            mock(ProtocolManager::class.java),
            createSettings().tabGlitch,
        )
        val actions = feature.createAddPlayerActions(DummyPlayerInfoAction::class.java)
        val expected = EnumSet.of(
            DummyPlayerInfoAction.ADD_PLAYER,
            DummyPlayerInfoAction.UPDATE_GAME_MODE,
            DummyPlayerInfoAction.UPDATE_LISTED,
            DummyPlayerInfoAction.UPDATE_LATENCY,
            DummyPlayerInfoAction.UPDATE_DISPLAY_NAME,
        )
        assertEquals(expected, actions)
    }

    @Test
    fun `held item glitch restores the original hotbar slot even after switching slots`() {
        mockStatic(Bukkit::class.java).use { bukkit ->
            val plugin = mock(JavaPlugin::class.java)
            val scheduler = mock(BukkitScheduler::class.java)
            val player = mock(Player::class.java)
            val inventory = mock(PlayerInventory::class.java)
            val originalItem = mock(ItemStack::class.java)
            val glitchedItem = mock(ItemStack::class.java)
            val restoredItem = mock(ItemStack::class.java)
            val glitchedMeta = mock(ItemMeta::class.java)

            val callbacks = mutableListOf<Runnable>()
            var nextTaskId = 0
            bukkit.`when`<BukkitScheduler> { Bukkit.getScheduler() }.thenReturn(scheduler)
            doAnswer { invocation ->
                callbacks += invocation.getArgument<Runnable>(1)
                mock(BukkitTask::class.java).also { `when`(it.taskId).thenReturn(++nextTaskId) }
            }.`when`(scheduler).runTaskLater(eq(plugin), any(Runnable::class.java), anyLong())

            `when`(player.uniqueId).thenReturn(UUID.randomUUID())
            `when`(player.name).thenReturn("QuQuLa89")
            `when`(player.isOnline).thenReturn(true)
            `when`(player.inventory).thenReturn(inventory)
            `when`(inventory.heldItemSlot).thenReturn(0)
            `when`(inventory.getItem(0)).thenReturn(originalItem, restoredItem)
            `when`(originalItem.type).thenReturn(Material.STONE)
            `when`(originalItem.clone()).thenReturn(glitchedItem)
            `when`(glitchedItem.itemMeta).thenReturn(glitchedMeta)

            val sentPackets = mutableListOf<Pair<Int, ItemStack>>()
            val settings = createSettings {
                set("hallucination.held-item.duration-ticks", 30L)
                set("hallucination.held-item.names", listOf("&4%player%の記憶"))
            }
            val feature = HallucinationFeature(
                plugin,
                mock(ProtocolManager::class.java),
                settings.hallucination,
            ) { _, item, slot ->
                sentPackets += slot to item
                true
            }
            setEnabled(feature, true)

            val glitchMethod = HallucinationFeature::class.java.getDeclaredMethod(
                "glitchHeldItem",
                Player::class.java,
            ).apply { isAccessible = true }
            glitchMethod.invoke(feature, player)

            verify(glitchedMeta).displayName(any(Component::class.java))
            assertEquals(1, sentPackets.size)
            assertEquals(0 to glitchedItem, sentPackets[0])

            `when`(inventory.heldItemSlot).thenReturn(1)
            callbacks.single().run()

            assertEquals(2, sentPackets.size)
            assertEquals(0 to restoredItem, sentPackets[1])
        }
    }

    @Test
    fun `held item glitch skips creative and spectator players without sending set slot packet`() {
        val plugin = mock(JavaPlugin::class.java)
        val settings = createSettings {
            set("hallucination.held-item.duration-ticks", 30L)
            set("hallucination.held-item.names", listOf("&4%player%の記憶"))
        }
        val sentPackets = mutableListOf<Pair<Int, ItemStack>>()
        val feature = HallucinationFeature(
            plugin,
            mock(ProtocolManager::class.java),
            settings.hallucination,
        ) { _, item, slot ->
            sentPackets += slot to item
            true
        }
        setEnabled(feature, true)

        val glitchMethod = HallucinationFeature::class.java.getDeclaredMethod(
            "glitchHeldItem",
            Player::class.java,
        ).apply { isAccessible = true }

        for (mode in listOf(GameMode.CREATIVE, GameMode.SPECTATOR)) {
            val player = mock(Player::class.java)
            val inventory = mock(PlayerInventory::class.java)
            val item = mock(ItemStack::class.java)
            `when`(player.uniqueId).thenReturn(UUID.randomUUID())
            `when`(player.gameMode).thenReturn(mode)
            `when`(player.inventory).thenReturn(inventory)
            `when`(inventory.heldItemSlot).thenReturn(0)
            `when`(inventory.getItem(0)).thenReturn(item)
            `when`(item.type).thenReturn(Material.DIAMOND_SWORD)

            glitchMethod.invoke(feature, player)
            verify(player, never()).inventory
        }

        assertTrue(sentPackets.isEmpty())
    }

    @Test
    fun `underwater darkness uses isUnderWater without querying blocks`() {
        mockStatic(Bukkit::class.java).use { bukkit ->
            val plugin = mock(JavaPlugin::class.java)
            val player = mock(Player::class.java)
            val world = mock(World::class.java)
            bukkit.`when`<Collection<Player>> { Bukkit.getOnlinePlayers() }.thenReturn(listOf(player))

            `when`(player.uniqueId).thenReturn(UUID.randomUUID())
            `when`(player.isDead).thenReturn(false)
            `when`(player.isUnderWater).thenReturn(true)

            val settings = createSettings {
                set("hallucination.underwater-darkness.chance", 1.0)
                set("hallucination.underwater-darkness.duration-ticks", 80)
            }
            val feature = HallucinationFeature(plugin, mock(ProtocolManager::class.java), settings.hallucination)
            setEnabled(feature, true)

            val method = HallucinationFeature::class.java.getDeclaredMethod("checkUnderwaterDarkness").apply {
                isAccessible = true
            }
            method.invoke(feature)

            verify(player).addPotionEffect(any(PotionEffect::class.java))
            verify(player, never()).eyeLocation
            verify(world, never()).getBlockAt(anyInt(), anyInt(), anyInt())
        }
    }

    @Test
    fun `behindLocation falls back to body yaw when looking straight up or down`() {
        val world = mock(World::class.java)
        val player = mock(Player::class.java)
        val baseLocation = Location(world, 10.0, 64.0, 10.0, 90.0f, 0.0f)

        for (pitch in listOf(90.0f, -90.0f)) {
            `when`(player.location).thenReturn(baseLocation.clone())
            `when`(player.eyeLocation).thenReturn(Location(world, 10.0, 65.6, 10.0, 90.0f, pitch))

            val behind = MathUtil.behindLocation(player, 5.0)
            assertTrue(abs(behind.x - 15.0) < 1.0e-6, "expected x=15.0 for pitch=$pitch, got ${behind.x}")
            assertTrue(abs(behind.z - 10.0) < 1.0e-6, "expected z=10.0 for pitch=$pitch, got ${behind.z}")
        }
    }

    @Test
    fun `observeWatchers removes watcher immediately when player dies or changes world`() {
        mockStatic(Bukkit::class.java).use { bukkit ->
            val plugin = mock(JavaPlugin::class.java)
            val worldA = mock(World::class.java)
            val worldB = mock(World::class.java)
            val settings = createSettings {
                set("unseen-watcher.lifetime-ticks", 200L)
            }
            val activeWatcherClass = Class.forName(
                "com.ququla89.digitalhorror.feature.UnseenWatcherFeature\$ActiveWatcher",
            )
            val activeWatcherCtor = activeWatcherClass.getDeclaredConstructor(
                ArmorStand::class.java,
                Long::class.javaPrimitiveType,
            ).apply { isAccessible = true }
            val observeMethod = UnseenWatcherFeature::class.java.getDeclaredMethod("observeWatchers").apply {
                isAccessible = true
            }
            val watchersField = UnseenWatcherFeature::class.java.getDeclaredField("watchers").apply {
                isAccessible = true
            }

            // Case 1: player is dead
            val deadPlayerId = UUID.randomUUID()
            val deadPlayer = mock(Player::class.java)
            val watcherForDead = mock(ArmorStand::class.java)
            `when`(deadPlayer.uniqueId).thenReturn(deadPlayerId)
            `when`(deadPlayer.isOnline).thenReturn(true)
            `when`(deadPlayer.isDead).thenReturn(true)
            `when`(deadPlayer.world).thenReturn(worldA)
            `when`(watcherForDead.isValid).thenReturn(true)
            `when`(watcherForDead.world).thenReturn(worldA)
            bukkit.`when`<Player?> { Bukkit.getPlayer(deadPlayerId) }.thenReturn(deadPlayer)

            val featureDead = UnseenWatcherFeature(plugin, settings.unseenWatcher)
            setEnabled(featureDead, true)
            @Suppress("UNCHECKED_CAST")
            val watchersDead = watchersField.get(featureDead) as MutableMap<UUID, Any>
            watchersDead[deadPlayerId] = activeWatcherCtor.newInstance(watcherForDead, 0L)
            observeMethod.invoke(featureDead)

            verify(watcherForDead).remove()
            assertTrue(watchersDead.isEmpty())

            // Case 2: player changed world
            val movedPlayerId = UUID.randomUUID()
            val movedPlayer = mock(Player::class.java)
            val watcherForMoved = mock(ArmorStand::class.java)
            `when`(movedPlayer.uniqueId).thenReturn(movedPlayerId)
            `when`(movedPlayer.isOnline).thenReturn(true)
            `when`(movedPlayer.isDead).thenReturn(false)
            `when`(movedPlayer.world).thenReturn(worldB)
            `when`(watcherForMoved.isValid).thenReturn(true)
            `when`(watcherForMoved.world).thenReturn(worldA)
            bukkit.`when`<Player?> { Bukkit.getPlayer(movedPlayerId) }.thenReturn(movedPlayer)

            val featureMoved = UnseenWatcherFeature(plugin, settings.unseenWatcher)
            setEnabled(featureMoved, true)
            @Suppress("UNCHECKED_CAST")
            val watchersMoved = watchersField.get(featureMoved) as MutableMap<UUID, Any>
            watchersMoved[movedPlayerId] = activeWatcherCtor.newInstance(watcherForMoved, 0L)
            observeMethod.invoke(featureMoved)

            verify(watcherForMoved).remove()
            assertTrue(watchersMoved.isEmpty())
        }
    }
}
