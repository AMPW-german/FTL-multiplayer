package xyz.znix.xftl.coop.client

import xyz.znix.xftl.Datafile
import java.security.MessageDigest

/** The content fingerprint the client and server must share before a lobby is joined. */
object CoopGameplayFingerprint {
    fun calculate(datafile: Datafile, enableAdvancedEdition: Boolean): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(if (enableAdvancedEdition) 1 else 0)
        val presentationFiles = setOf(
            "data/achievements.xml",
            "data/animations.xml",
            "data/dlcAnimations.xml",
            "data/music.xml",
            "data/sounds.xml",
        )
        datafile.getAllFiles()
            .filter { file ->
                file.name.startsWith("data/") &&
                    file.name.endsWith(".xml") &&
                    !file.name.substringAfter("data/").startsWith("text") &&
                    file.name !in presentationFiles
            }
            .sortedBy { it.name }
            .forEach { file ->
                digest.update(file.name.toByteArray(Charsets.UTF_8))
                digest.update(0.toByte())
                digest.update(datafile.read(file))
            }
        CoopGameplayFingerprint::class.java.getResourceAsStream("/assets/data/xftl_ships.xml")?.use {
            digest.update(it.readAllBytes())
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
