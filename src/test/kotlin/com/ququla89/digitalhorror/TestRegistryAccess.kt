package com.ququla89.digitalhorror

import io.papermc.paper.registry.RegistryAccess
import io.papermc.paper.registry.RegistryKey
import org.bukkit.Keyed
import org.bukkit.NamespacedKey
import org.bukkit.Registry
import org.bukkit.Sound
import org.bukkit.potion.PotionEffectType
import org.mockito.Mockito
import java.util.concurrent.ConcurrentHashMap

class TestRegistryAccess : RegistryAccess {
    @Suppress("OVERRIDE_DEPRECATION", "UNCHECKED_CAST")
    override fun <T : Keyed> getRegistry(type: Class<T>): Registry<T> =
        registries.computeIfAbsent(type) { createStubRegistry(type) } as Registry<T>

    @Suppress("UNCHECKED_CAST")
    override fun <T : Keyed> getRegistry(registryKey: RegistryKey<T>): Registry<T> = when (registryKey) {
        RegistryKey.SOUND_EVENT -> getRegistry(Sound::class.java) as Registry<T>
        RegistryKey.MOB_EFFECT -> getRegistry(PotionEffectType::class.java) as Registry<T>
        else -> Mockito.mock(Registry::class.java) as Registry<T>
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T : Keyed> createStubRegistry(type: Class<T>): Registry<T> {
        val entries = ConcurrentHashMap<NamespacedKey, T>()
        val registry = Mockito.mock(Registry::class.java) as Registry<T>
        Mockito.`when`(registry.get(Mockito.any(NamespacedKey::class.java))).thenAnswer { invocation ->
            val key = invocation.getArgument<NamespacedKey>(0)
            entries.computeIfAbsent(key) { Mockito.mock(type) }
        }
        Mockito.`when`(registry.getOrThrow(Mockito.any(NamespacedKey::class.java))).thenAnswer { invocation ->
            val key = invocation.getArgument<NamespacedKey>(0)
            entries.computeIfAbsent(key) { Mockito.mock(type) }
        }
        return registry
    }

    private companion object {
        val registries = ConcurrentHashMap<Class<*>, Registry<*>>()
    }
}
