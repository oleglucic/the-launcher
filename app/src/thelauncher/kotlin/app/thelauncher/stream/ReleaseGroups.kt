package app.thelauncher.stream

/**
 * Who made a release says much about how good it looks. Lists kept by the people of TRaSH Guides
 * (https://trash-guides.info, MIT License, Copyright (c) TRaSH), as of December 2026: groups known for
 * careful work, and groups known for starved or broken files. Everyone else: no opinion.
 */
internal object ReleaseGroups {
	private val GOOD = """
		12gaugeshotgun 3l abbie ajp69 apex atelier bbq bhdstudio bizkit bloom bluranium blutonium bmf byndr c0ke chotab cinephiles cmrg
		crfw crisc crud ctrlhd dariush db decibel don dooky ea ebp edph epsilon fiend flights flux framestor geek gnome gnomission hallowed
		hidt hifi hisd hone hqmux ift kings kitsune kralimarko lolhd lord madsky mainframe miu monkee mzabi ncmt ninjacentral nosivid npms
		ntb ntg phoenix piramidhead playbd playhd playweb pmp pter ptp qoq randombytes rawr roccat sa89 sbr sic sicfoi sigma slignome smurf
		solar sphd sumvision surfinbird swaglander tayto tdd tepes thefarm tnp toa tommy triton viethd w4nk3r webdv wildcat xebec z0n3
		zorosenpai zq
	""".words()
	private val POOR = """
		126811 24xhd 41rgb 4k4u alfahd aoc aroma axxo azaze barc0de bat bauckley bdc beast blackbit bnd btm c1nem4 c4k c76 cddhd chaos chd
		cine cleanup collective cory creative24 crewsade ctfoh cypher d3g ddr dnl drx eniahd epic eureka extreme fangding0 feranki1980 ff
		fgt fmd foxx frds fs fzhd g4ris galaxyrg ghd gpthd gueira hdhub4u hds hdt hdtime hdwing intenso iplanet ivy jennaortega jff kc
		kingdom kira l0sernight lama lcd leffe liber8 ligas lucy markii megusta mesc mge mhd mlh msd mteam mysilu n3g4n nhanc3 nhd nikt0
		nogroup nsd oft oldt onlymovie pahe patomiel pd prodji psa pthome ptnk rarbg rbb rdn rifftrax riper rk ru4hd santi scene shd
		shieldbearer sigla stuttershit sunscreen syncup tars tbs tekno3d tigole tiko tm tokar86a turg tvr visionplushdr vnlls waf wiki wtv
		x0r xiquexique yatogam1 yify yts yusukefla zeus zigzag znm
	""".words()
	private val NAME = Regex("-([A-Za-z0-9]{2,})(?:[ ._]?\\[[^\\]]*])?$")

	/** 1: careful, -1: poor, 0: unknown. [name] without the file type. */
	fun repute(name: String): Int {
		val group = NAME.find(name.trim())?.groupValues?.get(1)?.lowercase() ?: return 0
		return if (group in GOOD) 1 else if (group in POOR) -1 else 0
	}

	private fun String.words(): Set<String> = trim().split(Regex("\\s+")).toHashSet()
}
