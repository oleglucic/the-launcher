package app.thelauncher.net

/**
 * Careful translation of short photo captions ("Brown bear fishing in a river, Katmai National
 * Park, Alaska"): proper names stay as written (Sierra, Katmai), well-known countries and regions
 * get their Serbian names (Scotland → Škotska), generic geography is translated around them
 * (Katmai National Park → Nacionalni park Katmai), and a leading month keeps its base form.
 *
 * Names are swapped for [[n]] placeholders before translating (the translators leave those alone)
 * and put back afterwards.
 */
object CaptionTranslation {
	/** Capitalised words that are ordinary words, not names: these get translated. */
	private val generic = setOf(
		"National", "Park", "Parks", "Lake", "Lakes", "River", "Mountain", "Mountains", "Mount", "Island", "Islands",
		"Beach", "Bay", "Valley", "Forest", "Desert", "Canyon", "Falls", "Coast", "Sea", "Ocean", "Gulf", "Peninsula",
		"Glacier", "Cave", "Hills", "Reserve", "Sanctuary", "Garden", "Gardens", "Bridge", "Castle", "Cathedral",
		"Church", "Palace", "Tower", "Square", "Old", "Town", "City", "Northern", "Southern", "Eastern", "Western",
		"North", "South", "East", "West", "Lights", "Nature", "State", "Wildlife", "Marine", "Monument", "Natural",
		"Area", "Range", "Fjord", "Volcano", "Harbour", "Harbor", "Lighthouse", "Temple", "Village", "Region",
		"The", "A", "An", "In", "On", "At", "Of", "And", "With", "From", "Near", "Over", "Under",
		"January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December",
		"Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday",
	)

	/** Names Serbian normally writes its own way. Everything else stays as written. */
	private val serbianNames = mapOf(
		"United States" to "SAD", "USA" to "SAD", "United Kingdom" to "Velika Britanija", "England" to "Engleska",
		"Scotland" to "Škotska", "Wales" to "Vels", "Ireland" to "Irska", "Northern Ireland" to "Severna Irska",
		"Norway" to "Norveška", "Sweden" to "Švedska", "Finland" to "Finska", "Denmark" to "Danska", "Iceland" to "Island",
		"Germany" to "Nemačka", "France" to "Francuska", "Italy" to "Italija", "Spain" to "Španija", "Portugal" to "Portugalija",
		"Netherlands" to "Holandija", "Belgium" to "Belgija", "Switzerland" to "Švajcarska", "Austria" to "Austrija",
		"Greece" to "Grčka", "Croatia" to "Hrvatska", "Serbia" to "Srbija", "Slovenia" to "Slovenija", "Montenegro" to "Crna Gora",
		"Hungary" to "Mađarska", "Poland" to "Poljska", "Czech Republic" to "Češka", "Czechia" to "Češka", "Romania" to "Rumunija",
		"Bulgaria" to "Bugarska", "Turkey" to "Turska", "Türkiye" to "Turska", "Russia" to "Rusija", "Ukraine" to "Ukrajina",
		"China" to "Kina", "Japan" to "Japan", "South Korea" to "Južna Koreja", "India" to "Indija", "Indonesia" to "Indonezija",
		"Thailand" to "Tajland", "Vietnam" to "Vijetnam", "Philippines" to "Filipini", "Malaysia" to "Malezija",
		"Australia" to "Australija", "New Zealand" to "Novi Zeland", "Canada" to "Kanada", "Mexico" to "Meksiko",
		"Brazil" to "Brazil", "Argentina" to "Argentina", "Chile" to "Čile", "Peru" to "Peru", "Colombia" to "Kolumbija",
		"South Africa" to "Južna Afrika", "Kenya" to "Kenija", "Tanzania" to "Tanzanija", "Namibia" to "Namibija",
		"Botswana" to "Bocvana", "Morocco" to "Maroko", "Egypt" to "Egipat", "Madagascar" to "Madagaskar",
		"Antarctica" to "Antarktik", "Arctic" to "Arktik", "Greenland" to "Grenland", "Alaska" to "Aljaska",
		"California" to "Kalifornija", "Hawaii" to "Havaji", "Texas" to "Teksas", "New York" to "Njujork",
		"Colorado" to "Kolorado", "Utah" to "Juta", "Arizona" to "Arizona", "Florida" to "Florida", "Patagonia" to "Patagonija",
		"Scandinavia" to "Skandinavija", "Europe" to "Evropa", "Africa" to "Afrika", "Asia" to "Azija",
	)

	private val monthBase = mapOf(
		"januara" to "Januar", "februara" to "Februar", "marta" to "Mart", "aprila" to "April", "maja" to "Maj", "juna" to "Jun",
		"jula" to "Jul", "avgusta" to "Avgust", "septembra" to "Septembar", "oktobra" to "Oktobar", "novembra" to "Novembar",
		"decembra" to "Decembar",
	)

	/** Swaps names for placeholders. Returns the text to translate and what to put back. */
	fun protect(english: String): Pair<String, List<String>> {
		val tokens = Regex("""[A-Za-zÀ-ÿ'’.-]+|[^A-Za-zÀ-ÿ'’.-]+""").findAll(english).map { it.value }.toList()
		val out = StringBuilder()
		val names = mutableListOf<String>()
		var i = 0
		var first = true
		while (i < tokens.size) {
			val t = tokens[i]
			val isWord = t.first().isLetter()
			// The first word is a name too when it starts a capitalised group ("Kilchurn Castle…"),
			// stands alone before a comma ("Lofoten, Norway"), or is a known place.
			val leadingName = first && isWord && t.first().isUpperCase() && t.trimEnd('.') !in generic && (
				tokens.getOrNull(i + 1)?.startsWith(",") == true ||
					(tokens.getOrNull(i + 1) == " " && tokens.getOrNull(i + 2)?.firstOrNull()?.isUpperCase() == true) ||
					t in serbianNames
				)
			if (isWord && (!first || leadingName) && t.first().isUpperCase() && t.trimEnd('.') !in generic) {
				// Group consecutive capitalised name words ("Sierra Nevada", "New Zealand").
				val group = StringBuilder(t)
				var j = i + 1
				while (j + 1 < tokens.size && tokens[j] == " " && tokens[j + 1].first().isUpperCase() && tokens[j + 1].trimEnd('.') !in generic) {
					group.append(' ').append(tokens[j + 1]); j += 2
				}
				val name = group.toString()
				names += serbianNames[name] ?: name
				out.append("[[").append(names.size).append("]]")
				i = j
			} else {
				out.append(t)
				i++
			}
			if (isWord) first = false
		}
		return out.toString() to names
	}

	/** Serbian puts the generic word first: "[[1]] Nacionalni park" → "Nacionalni park [[1]]". */
	private val genericAfterName = Regex(
		"""\[\[(\d+)]] (nacionalni park|državni park|prirodni park|rezervat prirode|jezero|reka|planine|planina|ostrvo|ostrva|zaliv|dolina|kanjon|vodopadi|vodopad|plaža|šuma|pustinja|glečer|pećina|zamak|katedrala|dvorac|most|obala|poluostrvo|fjord|vulkan|svetionik|hram|selo|grad)""",
		RegexOption.IGNORE_CASE,
	)

	fun restore(translated: String, names: List<String>, english: String): String {
		var s = genericAfterName.replace(translated) { m -> m.groupValues[2] + " [[" + m.groupValues[1] + "]]" }
		names.forEachIndexed { k, n -> s = s.replace("[[${k + 1}]]", n).replace("[[ ${k + 1} ]]", n) }
		// "November in …" is a heading: base form of the month, not "novembra u …".
		val firstWord = english.trimStart().substringBefore(' ')
		if (firstWord in generic && firstWord.endsWith("ber") || firstWord in setOf("January", "February", "March", "April", "May", "June", "July", "August")) {
			val lead = s.trimStart().substringBefore(' ')
			monthBase[lead.lowercase()]?.let { s = it + s.trimStart().removePrefix(lead) }
		}
		// After a comma a moved generic word starts a new part: "…, Nacionalni park Katmai".
		return s.replaceFirstChar { it.uppercase() }
			.replace(Regex(""", (nacionalni|državni|prirodni) park""")) { m -> ", " + m.value.removePrefix(", ").replaceFirstChar { it.uppercase() } }
	}
}
