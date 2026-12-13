package fr.sakemaer.relais.features.onboarding.domain.model

import java.util.Locale
import kotlin.random.Random

/**
 * Generates friendly two-word display names (`Adjective Animal` / `Animal Adjectif`).
 */
object RandomDisplayNameGenerator {

    private data class FrAnimal(val name: String, val feminine: Boolean)
    private data class FrAdj(val masc: String, val fem: String)

    private val frAnimals = listOf(
        FrAnimal("Renard", false), FrAnimal("Loutre", true), FrAnimal("Lynx", false),
        FrAnimal("Chouette", true), FrAnimal("Faucon", false), FrAnimal("Gazelle", true),
        FrAnimal("Bison", false), FrAnimal("Panthère", true), FrAnimal("Castor", false),
        FrAnimal("Mésange", true), FrAnimal("Louveteau", false), FrAnimal("Hermine", true),
        FrAnimal("Blaireau", false), FrAnimal("Tortue", true), FrAnimal("Aigle", false),
        FrAnimal("Belette", true), FrAnimal("Cerf", false), FrAnimal("Cigogne", true),
        FrAnimal("Dauphin", false), FrAnimal("Hirondelle", true), FrAnimal("Panda", false),
        FrAnimal("Marmotte", true), FrAnimal("Colibri", false), FrAnimal("Baleine", true),
        FrAnimal("Caribou", false),
    )

    private val frAdjectives = listOf(
        FrAdj("Agile", "Agile"), FrAdj("Serein", "Sereine"), FrAdj("Curieux", "Curieuse"),
        FrAdj("Paisible", "Paisible"), FrAdj("Vif", "Vive"), FrAdj("Brillant", "Brillante"),
        FrAdj("Discret", "Discrète"), FrAdj("Hardi", "Hardie"), FrAdj("Calme", "Calme"),
        FrAdj("Alerte", "Alerte"), FrAdj("Astucieux", "Astucieuse"), FrAdj("Vaillant", "Vaillante"),
        FrAdj("Fidèle", "Fidèle"), FrAdj("Rapide", "Rapide"), FrAdj("Solaris", "Solaris"),
        FrAdj("Audacieux", "Audacieuse"), FrAdj("Joyeux", "Joyeuse"), FrAdj("Loyal", "Loyale"),
        FrAdj("Limpide", "Limpide"), FrAdj("Nomade", "Nomade"), FrAdj("Furtif", "Furtive"),
        FrAdj("Radieux", "Radieuse"), FrAdj("Robuste", "Robuste"), FrAdj("Intrépide", "Intrépide"),
        FrAdj("Subtil", "Subtile"),
    )

    private val enAdjectives = listOf(
        "Agile", "Calm", "Swift", "Curious", "Gentle", "Bright", "Quiet", "Brave",
        "Clever", "Alert", "Steady", "Loyal", "Bold", "Nimble", "Serene", "Keen",
        "Silent", "Vivid", "Kind", "Noble", "Witty", "Wild", "True", "Amber", "Silver",
    )

    private val enAnimals = listOf(
        "Fox", "Otter", "Lynx", "Owl", "Falcon", "Gazelle", "Bison", "Panther",
        "Beaver", "Sparrow", "Wolf", "Ermine", "Badger", "Turtle", "Eagle",
        "Ferret", "Stag", "Heron", "Dolphin", "Swallow", "Panda", "Marmot",
        "Finch", "Whale", "Caribou",
    )

    fun generate(
        isFrench: Boolean = Locale.getDefault().language.equals("fr", ignoreCase = true),
        exclude: String? = null,
        random: Random = Random.Default,
    ): String {
        var candidate = rollOnce(isFrench, random)
        var attempts = 0
        while (candidate == exclude && attempts < 8) {
            candidate = rollOnce(isFrench, random)
            attempts++
        }
        return candidate
    }

    private fun rollOnce(isFrench: Boolean, random: Random): String = if (isFrench) {
        val animal = frAnimals[random.nextInt(frAnimals.size)]
        val adj = frAdjectives[random.nextInt(frAdjectives.size)]
        val adjWord = if (animal.feminine) adj.fem else adj.masc
        "${animal.name} $adjWord"
    } else {
        val adj = enAdjectives[random.nextInt(enAdjectives.size)]
        val animal = enAnimals[random.nextInt(enAnimals.size)]
        "$adj $animal"
    }
}
