package io.nekohasekai.sagernet.outbound.config

import io.nekohasekai.sagernet.outbound.link.Hosts

import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.Outbound
import io.nekohasekai.sagernet.outbound.OutboundChecks
import io.nekohasekai.sagernet.outbound.json.JsonArray
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.json.JsonValues
import io.nekohasekai.sagernet.outbound.json.jsonObjectOf
import io.nekohasekai.sagernet.outbound.types.AutoSelector
import io.nekohasekai.sagernet.outbound.types.Chain
import io.nekohasekai.sagernet.plugin.PluginOutbound
import io.nekohasekai.sagernet.route.OutboundIds
import io.nekohasekai.sagernet.route.RouteProfile
import io.nekohasekai.sagernet.route.RuleSets
import io.nekohasekai.sagernet.route.RuleType
import io.nekohasekai.sagernet.validation.Empty
import io.nekohasekai.sagernet.validation.Validation
import io.nekohasekai.sagernet.validation.vtr

/**
 * The desktop's config generator (src/configs/generate.cpp) for the Android app: [build] is BuildSingBoxConfig
 * (:2319-2395) for one selected profile under the route profile of [routing], [buildTest] is BuildTestConfig
 * (:2544-2693) for a batch of URL-test candidates. Sections are emitted in the desktop's order and serialised
 * compact with sorted keys, so a config matches the desktop's byte for byte wherever the inputs match.
 *
 * Not generated on Android (desktop-only or out of scope): raw route profiles, the `hijack` / `hijack-dns`
 * inbounds, route_exclude_address_set, TLS spoof, extra cores, auxiliary VPN endpoints and the OpenVPN /
 * OpenConnect tunnel DNS servers, the L3 bridge and Tailscale profiles.
 */
class ConfigGenerator @JvmOverloads constructor(
    private val profiles: ProfileProvider,
    private val settings: GeneratorSettings,
    private val buildContext: BuildContext = BuildContext.DEFAULT,
    private val routing: RoutingInput = RoutingInput.DEFAULT,
    /** Unix seconds: result freshness and warm-health ages of auto-selector members. */
    private val clock: () -> Long = { System.currentTimeMillis() / 1000 },
) {

    /**
     * The config for the started profile [profileId]; [landingProxyId] becomes the exit and [frontProxyId] the
     * entry of the main chain when > 0 (the group's landing / front proxy, generate.cpp:1815-1832). An auto-selector
     * ignores both: each member is built with the landing / front proxy of the tracked group it came from, the one its
     * plan checked it against. The bridge ports go to [ports], which the box running the config closes; without one
     * they are leased for the build only. [groupName] names the group when its landing / front proxy is gone.
     */
    @JvmOverloads
    fun build(
        profileId: Long, landingProxyId: Long = -1, frontProxyId: Long = -1, ports: PortLease? = null, groupName: String = "",
    ): GeneratedConfig {
        val lease = ports ?: PortLease()
        try {
            return buildLeased(profileId, landingProxyId, frontProxyId, lease, groupName)
        } finally {
            if (ports == null) lease.close()
        }
    }

    private fun buildLeased(profileId: Long, landingProxyId: Long, frontProxyId: Long, ports: PortLease, groupName: String): GeneratedConfig {
        val reads = RecordingProfiles(profiles)
        val profile = reads.get(profileId) ?: return GeneratedConfig.failure("Profile $profileId does not exist")
        if (profile.invalid) return GeneratedConfig.failure("Profile $profileId has a type this build cannot use: ${profile.type}")
        // A custom full config is the whole core config (:2320-2350), never wrapped in WARP.
        val custom = TypeAccess.asCustom(profile)
        if (custom != null && custom.isFullConfig()) {
            val core = custom.build(buildContext).json
            if (core.isEmpty()) return GeneratedConfig.failure("Custom full config is not a valid JSON object")
            return GeneratedConfig(
                coreConfig = core.toCompact(),
                xrayConfig = null,
                needXray = false,
                xrayDnsStrategy = "",
                xrayFullConfigs = emptyList(),
                outboundTags = emptyList(),
                tagToProfileId = emptyMap(),
                fullConfigs = emptyMap(),
                skipped = emptyMap(),
                tunIPv4Cidr = tunIPv4CidrOf(core),
                error = null,
                involvedProfileIds = reads.ids,
                adblockRoutingPolicy = io.nekohasekai.sagernet.route.RoutingAdblockPolicy.compile(null, settings.adblockRoutingOnly),
            )
        }
        val route = routing.profile?.let(::routeProfileForBuild)
            ?: return GeneratedConfig.failure("Routing profile does not exist, try resetting the route profile in Routing Settings")

        val state = BuildState(forTest = false, ports)
        val chains = ChainBuilder(reads, buildContext, state, if (settings.enableWarp) WarpHop.outbound(settings) else null)
        // One plan serves the Xray decision and the build (the desktop plans twice, :446-452 and :1631): the started
        // selector's, or that of a chain's selector hop.
        val selectorHop = if (profile.type == "chain") chains.selectorHop(profile) else null
        val plan = when {
            profile is AutoSelector -> AutoSelectorPlanner(routing.selectors, clock, buildContext).plan(profileId, profile)
            selectorHop != null -> AutoSelectorPlanner(routing.selectors, clock, buildContext).plan(selectorHop.first, selectorHop.second)
            else -> null
        }
        val landing = if (profile is AutoSelector) -1L else landingProxyId
        val front = if (profile is AutoSelector) -1L else frontProxyId

        calculatePrerequisites(state, chains, reads, profile, route, landing, front, plan)
        if (state.failed) return GeneratedConfig.failure(state.error)
        if (settings.enableWarp) {
            chains.warp = WarpHop.outbound(settings, forceMasqueH2 = !state.proxySupportsUdp)
        }

        buildLogSection(state)
        buildLxSection(state)
        buildNtpSection(state)
        buildCertificateSection(state)
        buildInboundSection(state)
        if (state.failed) return GeneratedConfig.failure(state.error)
        val origin = HopOrigin(profile, listOf(ChainGroup(groupName, landing, front)))
        buildOutboundsSection(state, chains, reads, profile, profileId, landing, front, plan, selectorHop, origin)
        if (state.failed) return GeneratedConfig.failure(state.error)
        buildDnsSection(state, useDnsObj = true)
        buildRouteSection(state, route)
        if (state.failed) return GeneratedConfig.failure(state.error)
        buildExperimentalSection(state)
        buildServicesSection(state)
        buildXrayConfig(state)
        if (state.failed) return GeneratedConfig.failure(state.error)

        val anyXray = state.isXrayNeeded || state.xrayFullConfigs.isNotEmpty()
        return GeneratedConfig(
            coreConfig = state.coreConfig.toCompact(),
            xrayConfig = if (state.isXrayNeeded) state.xrayConfig.toCompact() else null,
            needXray = state.isXrayNeeded,
            xrayDnsStrategy = if (anyXray) buildContext.xrayOutboundDomainStrategy() else "",
            xrayFullConfigs = ArrayList(state.xrayFullConfigs),
            outboundTags = emptyList(),
            tagToProfileId = emptyMap(),
            fullConfigs = emptyMap(),
            skipped = emptyMap(),
            tunIPv4Cidr = state.tunIPv4Cidr,
            error = null,
            involvedProfileIds = reads.ids,
            autoSelector = state.autoSelector,
            routeRuleOrigins = ArrayList(state.routeRuleOrigins),
            outboundNames = outboundNames(state, profile),
            rootTproxy = if (settings.tproxyRoot) rootTproxyCapture(state) else null,
            adblockRoutingPolicy = state.adblockRoutingPolicy,
        )
    }

    /**
     * outboundNames (generate.cpp): the tags a route decision can name, by the profile behind them. Read through the
     * unrecorded [profiles], so naming adds nothing to involvedProfileIds.
     */
    private fun outboundNames(state: BuildState, profile: Outbound): Map<String, String> {
        val names = LinkedHashMap<String, String>()
        state.autoSelector?.members?.forEach { (tag, id) -> profiles.get(id)?.let { names[tag] = it.displayName() } }
        names[if (settings.enableWarp) Tags.WARP_BYPASS else Tags.PROXY] = profile.displayName()
        if (settings.enableWarp) names[Tags.PROXY] = "WARP"
        for ((id, tag) in state.prerequisites.outboundMap) {
            if (id < 0) continue
            profiles.get(id)?.let { names[tag] = it.displayName() }
        }
        return names
    }

    /**
     * The profile the build works on: a copy (the desktop copies it too, :1964) without its disabled rules, which the
     * desktop skips in every rule walk (23b5bfcb), and with the Linux-only `bypass` action turned into `route` to the
     * same outbound (D12), so it also feeds the DNS and tun lists like any route rule.
     */
    private fun routeProfileForBuild(profile: RouteProfile): RouteProfile = profile.copy().also { copy ->
        copy.rules.removeAll { it.disabled }
        for (rule in copy.rules) if (rule.action == "bypass") rule.action = "route"
    }

    /**
     * calculatePrerequisites (:542-745) minus auxiliary endpoints, the DNS-server hijack and extra cores: the WARP
     * identity check, the Xray decision, the route outbounds, the rule-sets, the DNS site lists and the tun exclusions.
     */
    private fun calculatePrerequisites(
        state: BuildState, chains: ChainBuilder, reads: ProfileProvider, profile: Outbound, route: RouteProfile,
        landingProxyId: Long, frontProxyId: Long, plan: AutoSelectorPlan?,
    ) {
        val pre = state.prerequisites
        if (settings.enableWarp && WarpHop.missing(settings)) {
            state.error = WarpHop.missingError()
            return
        }
        state.warpBypassDefault = settings.enableWarp && route.default_outbound_id == OutboundIds.WARP_BYPASS
        pre.outboundMap[OutboundIds.PROXY] = Tags.PROXY
        pre.outboundMap[OutboundIds.DIRECT] = Tags.DIRECT
        pre.outboundMap[OutboundIds.WARP_BYPASS] = if (settings.enableWarp) Tags.WARP_BYPASS else Tags.PROXY
        state.proxyUsesXray = chains.proxyPathUsesXray(profile, plan?.build ?: emptyList())

        // Route outbounds (:580-618), each profile once (D12): a chain takes as many suffixes as it has hops.
        var suffix = 0
        for (id in route.usedOutboundIds()) {
            if (id < 0) continue
            val needed = reads.get(id)
            if (needed == null) {
                pre.outboundMap[id] = Tags.PROXY
                continue
            }
            if (needed.isExtraCore() || TypeAccess.isCustomFullConfig(needed) || needed.isXrayFullConfig()) {
                state.error = "Outbounds used in routing profile cannot use an extra core or be a custom full config"
                return
            }
            val hopIds = ArrayList<Long>()
            if (needed.type == "chain") {
                val rawHops = TypeAccess.chainHops(needed)
                val hops = rawHops.filter { reads.get(it) != null }
                if (hops.isEmpty()) {
                    pre.outboundMap[id] = Tags.PROXY
                    continue
                }
                for (hopId in hops) {
                    val hop = reads.get(hopId)!!
                    if (hop.isExtraCore() || TypeAccess.isCustomFullConfig(hop) || hop.isXrayFullConfig() || hop.type == "chain") {
                        state.error = "Chain hops in routing profile cannot use an extra core, a custom full config, or be of type chain"
                        return
                    }
                    if (hop.type == "autoselector") {
                        state.error = vtr(R.string.route_outbound_chain_selector, needed.displayTypeAndName())
                        return
                    }
                    if (chains.usesXrayCore(hop)) state.proxyUsesXray = true
                }
                hopIds.addAll(hops.asReversed())
            } else {
                if (chains.usesXrayCore(needed)) state.proxyUsesXray = true
                hopIds.add(id)
            }
            // Wrapped in its own group's landing / front, as when the profile is started on its own (a1d1229c).
            val group = reads.groupOf(id)
            if (group != null) {
                for (proxyId in listOf(group.landingProxyId, group.frontProxyId)) {
                    val proxy = (if (proxyId > 0) reads.get(proxyId) else null) ?: continue
                    // No extra core starts for a route chain, and a full config would take over the shared Xray config.
                    if (proxy.isExtraCore() || TypeAccess.isCustomFullConfig(proxy) || proxy.isXrayFullConfig()) {
                        state.error = "Group \"${group.name}\" has a front or landing proxy that uses an extra core or is a full config, so its profiles cannot be routing rule outbounds"
                        return
                    }
                    if (chains.usesXrayCore(proxy)) state.proxyUsesXray = true
                }
                if (group.landingProxyId > 0) hopIds.add(0, group.landingProxyId)
                if (group.frontProxyId > 0) hopIds.add(group.frontProxyId)
            }
            pre.outboundMap[id] = hopTag(Tags.ROUTE_CHAIN_PREFIX, suffix)
            pre.routeOutboundGroups.add(RouteOutboundGroup(hopIds, group?.let { ChainGroup(it.name, it.landingProxyId, it.frontProxyId) }))
            suffix += chains.expandedSize(hopIds)
        }

        collectRuleSets(state, route)
        if (state.failed) return

        if (settings.enableDnsRouting) {
            for (entry in route.dnsSites()) {
                val selectors = DomainSelectors()
                parseDomainSelectors(entry.sites, selectors)
                val server = if (entry.outbound == OutboundIds.DIRECT) Tags.DNS_DIRECT else Tags.DNS_REMOTE
                pre.dnsRoutes.add(Triple(server, entry.conditions, selectors))
            }
            pre.dnsAutoDirect = route.proxiesOnlyListedSites() &&
                !(settings.deferRuleSets && pre.dnsRoutes.any { it.first == Tags.DNS_REMOTE && it.third.ruleSets.isNotEmpty() })
        }

        for (id in groupProxyIds(landingProxyId, frontProxyId, plan)) {
            if (id <= 0) continue
            val groupProxy = reads.get(id) ?: continue
            if (chains.usesXrayCore(groupProxy)) state.proxyUsesXray = true
        }

        if (settings.enableTunRouting && !settings.killSwitch) {
            pre.directIpCidrs.addAll(route.directIpCidrs())
        }

        if (settings.bypassLan) {
            val privateRanges = settings.privateRanges.mapNotNull { saved ->
                if (saved.isBlank()) return@mapNotNull null
                val range = DnsServers.routeExcludePrefix(saved)
                if (range.isEmpty() && settings.vpnMode && !state.forTest) {
                    Logs.w("Invalid TUN private range: ${saved.trim()}")
                }
                range.takeIf(String::isNotEmpty)
            }
            pre.bypassedPrivateRanges.addAll(route.lanBypassCidrs(privateRanges))
        }

        inspectPluginAndUdpCapabilities(state, reads, profile, landingProxyId, frontProxyId, plan)
    }

    /**
     * Scans all involved outbounds to detect external protocol plugins (which require `gvisor` TUN stack because
     * V4War excludes its own UID from TUN), TCP-only exits (which need DoH upgrade and QUIC reject), and Tor
     * exits (which need `.onion` FakeIP + proxy routing).
     */
    private fun inspectPluginAndUdpCapabilities(
        state: BuildState, reads: ProfileProvider, profile: Outbound,
        landingProxyId: Long, frontProxyId: Long, plan: AutoSelectorPlan?,
    ) {
        fun recordPluginFlags(outbound: Outbound) {
            if (outbound.isLocalSocksPlugin()) {
                state.usesExternalPlugin = true
                if ((outbound as? PluginOutbound)?.isTor() == true) state.usesTorPlugin = true
            }
        }
        fun hopSupportsUdp(outbound: Outbound): Boolean = when {
            outbound is PluginOutbound -> outbound.supportsUdp()
            outbound.type == "http" || outbound.type == "byedpi" -> false
            TypeAccess.asSocks(outbound)?.let { it.version == 4 && !it.socks4a } == true -> false
            else -> true
        }

        var routeSuffix = 0
        for (group in state.prerequisites.routeOutboundGroups) {
            val tag = hopTag(Tags.ROUTE_CHAIN_PREFIX, routeSuffix)
            for (id in group.hopIds) {
                val hop = reads.get(id) ?: continue
                recordPluginFlags(hop)
                if (!hopSupportsUdp(hop)) state.tcpOnlyRouteTags.add(tag)
            }
            routeSuffix += group.hopIds.sumOf {
                1 + (reads.get(it)?.dial?.clashDialers?.size ?: 0)
            }
        }

        if (profile is AutoSelector && plan != null) {
            var anySupportsUdp = false
            var inspectedMembers = 0
            for (id in plan.build) {
                val memberHops = ArrayList<Outbound>()
                plan.groupOf(id)?.landingProxyId?.takeIf { it > 0 }?.let { reads.get(it)?.let(memberHops::add) }
                reads.get(id)?.let(memberHops::add)
                plan.groupOf(id)?.frontProxyId?.takeIf { it > 0 }?.let { reads.get(it)?.let(memberHops::add) }
                if (memberHops.isEmpty()) continue
                inspectedMembers++
                memberHops.forEach(::recordPluginFlags)
                if (memberHops.all(::hopSupportsUdp)) anySupportsUdp = true
            }
            if (inspectedMembers > 0 && !anySupportsUdp) state.proxySupportsUdp = false
            return
        }

        val mainHops = ArrayList<Outbound>()
        if (landingProxyId > 0) reads.get(landingProxyId)?.let(mainHops::add)
        if (profile.type == "chain") {
            for (id in TypeAccess.chainHops(profile)) {
                val hop = reads.get(id) ?: continue
                if (hop is AutoSelector && plan != null) {
                    for (memberId in plan.build) {
                        plan.groupOf(memberId)?.landingProxyId?.takeIf { it > 0 }?.let { reads.get(it)?.let(::recordPluginFlags) }
                        reads.get(memberId)?.let(::recordPluginFlags)
                        plan.groupOf(memberId)?.frontProxyId?.takeIf { it > 0 }?.let { reads.get(it)?.let(::recordPluginFlags) }
                    }
                } else {
                    mainHops.add(hop)
                }
            }
        } else {
            mainHops.add(profile)
        }
        if (frontProxyId > 0) reads.get(frontProxyId)?.let(mainHops::add)

        for (hop in mainHops) {
            recordPluginFlags(hop)
            if (!hopSupportsUdp(hop)) state.proxySupportsUdp = false
        }
    }

    /**
     * Root mode without an interface (TPROXY) has no tun inbound to carry what the root helper captures: the per-app
     * lists, IPv6, and the tun's route_exclude_address minus the tun's own subnets.
     */
    private fun rootTproxyCapture(state: BuildState): RootTproxyCapture {
        val packages = perAppList()
        return RootTproxyCapture(
            includePackages = if (settings.perAppBypass) emptyList() else packages,
            excludePackages = if (settings.perAppBypass) packages else emptyList(),
            bypass = routeExcludeAddresses(state, tunSubnets = false),
            ipv6 = settings.ipv6Enabled,
        )
    }

    /**
     * The landing / front proxies the main path dials: the given pair and, with an auto-selector started or as a chain
     * hop, those of the groups its built members came from, each once.
     */
    private fun groupProxyIds(landingProxyId: Long, frontProxyId: Long, plan: AutoSelectorPlan?): Collection<Long> {
        val ids = linkedSetOf(frontProxyId, landingProxyId)
        if (plan == null) return ids
        for (id in plan.build) {
            val group = plan.groupOf(id) ?: continue
            ids.add(group.frontProxyId)
            ids.add(group.landingProxyId)
        }
        return ids
    }

    /**
     * get_used_rule_sets resolved the way buildRuleSetArray does (:1916-1936): an `.srs` URL downloads verbatim under
     * its hashed tag, a srslist name through the ruleset_mirror. Entries are trimmed and deduplicated by tag (the core
     * refuses a repeated tag), and an unknown name fails here instead of at core start (D12).
     */
    private fun collectRuleSets(state: BuildState, route: RouteProfile) {
        val sets = state.prerequisites.ruleSets
        for ((index, rule) in route.rules.withIndex()) {
            if (rule.type == RuleType.ENDPOINT_PREFERRED_BY.id) continue
            for (raw in rule.rule_set) {
                val entry = raw.trim()
                if (entry.isEmpty()) continue
                val tag = RuleSets.tagFor(entry)
                if (sets.containsKey(tag)) continue
                if (RuleSets.isUrl(entry)) {
                    sets[tag] = entry
                    continue
                }
                val listed = routing.catalog.urlOf(entry)
                if (listed == null) {
                    val ruleName = rule.name.ifBlank { "#${index + 1}" }
                    state.error = "Unknown rule-set \"$entry\" in rule \"$ruleName\" of routing profile \"${route.name}\""
                    return
                }
                sets[tag] = RuleSets.mirrorLink(listed, settings.rulesetMirror)
            }
        }
    }

    private fun parseDomainSelectors(items: List<String>, sink: DomainSelectors) = parseSelectorList(items) { prefix, value ->
        when (prefix) {
            "ruleset:" -> sink.ruleSets.add(value)
            "domain:" -> sink.domains.add(value)
            "suffix:" -> sink.suffixes.add(value)
            "keyword:" -> sink.keywords.add(value)
            "regex:" -> sink.regexes.add(value)
        }
    }

    /** parseSelectorList (:116-134): the first prefix a trimmed item starts with takes the trimmed rest, if any. */
    private fun parseSelectorList(items: List<String>, sink: (prefix: String, value: String) -> Unit) {
        for (raw in items) {
            val item = raw.trim()
            val prefix = SELECTOR_PREFIXES.firstOrNull { item.startsWith(it) } ?: continue
            val value = item.substring(prefix.length).trim()
            if (value.isNotEmpty()) sink(prefix, value)
        }
    }

    /**
     * One test box for every candidate at once (BuildTestConfig, :2544-2693): a candidate is a chain under the
     * prefix `proxy-<profile id>` whose ingress tag `proxy-<profile id>-0` is reported in
     * [GeneratedConfig.outboundTags]. The desktop numbers candidates per build instead; ids keep the tags of builds
     * that test at once (a failed probe's halves) apart, as the core's result buffers are process-wide. There is no
     * `proxy` tag, no inbounds except the Xray -> sing-box bridges, no experimental or services section, and the
     * DNS falls through to dns-direct. Xray candidates share one Xray config; custom Xray full configs each get
     * their own instance ([GeneratedConfig.xrayFullConfigs]). The bridge ports go to [ports] as in [build].
     */
    @JvmOverloads
    fun buildTest(candidates: List<TestCandidate>, ports: PortLease? = null): GeneratedConfig {
        val lease = ports ?: PortLease()
        try {
            return buildTestLeased(candidates, lease)
        } finally {
            if (ports == null) lease.close()
        }
    }

    /**
     * BuildChainStepTestConfig (generate.cpp): the chain editor's unsaved [hops], top first, as synthetic chains behind
     * the group's [frontProxyId]: hop i alone (from the second hop on) and hops 0..i in sequence, then the group's
     * [landingProxyId] alone and after every hop. They take ids from -2000000 down and are built under `step-<n>`
     * without the candidate check or the group hops; a hop that fails IsValid is not probed and ends the sequence.
     */
    @JvmOverloads
    fun buildChainStepTest(hops: List<Long>, landingProxyId: Long, frontProxyId: Long, ports: PortLease? = null): ChainStepBuild {
        if (hops.isEmpty()) return ChainStepBuild(error = vtr(R.string.chain_step_no_hops))
        val front = frontProxyId.takeIf { it > 0 } ?: -1L
        val landing = landingProxyId.takeIf { it > 0 } ?: -1L
        val involved = ArrayList(hops)
        if (front > 0) involved.add(front)
        if (landing > 0) involved.add(landing)
        for (id in involved) {
            val hop = profiles.get(id) ?: return ChainStepBuild(
                error = vtr(if (id == front || id == landing) R.string.chain_step_group_proxy_missing else R.string.chain_step_hop_missing),
            )
            if (hop.isExtraCore() || hop.isXrayFullConfig()) return ChainStepBuild(error = vtr(R.string.chain_step_untestable))
            if (hop.type == "autoselector") return ChainStepBuild(error = vtr(R.string.chain_step_selector))
        }
        val lease = ports ?: PortLease()
        try {
            val checker = ChainBuilder(profiles, buildContext.copy(buildingTestConfig = true), BuildState(forTest = true, lease))
            val rejected = rejectedMembers(checker, profiles, involved.distinct())
            for ((id, reason) in rejected) Logs.w("Invalid ent ${profiles.get(id)?.name.orEmpty()}: $reason")
            if (front in rejected || landing in rejected) return ChainStepBuild(error = vtr(R.string.chain_step_group_proxy_invalid))
            val invalidHops = hops.indices.filterTo(LinkedHashSet<Int>()) { hops[it] in rejected }
            val hasLanding = landing > 0

            val overrides = HashMap<Long, Outbound>()
            val probes = HashMap<Long, ChainStepProbe>()
            val exitTypes = HashMap<Long, String>()
            val candidates = ArrayList<TestCandidate>()
            var nextId = CHAIN_STEP_SYNTHETIC_ID_BASE
            fun addProbe(topFirst: List<Long>, probe: ChainStepProbe) {
                val chain = Chain()
                if (front > 0) chain.list.add(front)
                chain.list.addAll(topFirst)
                val id = nextId--
                overrides[id] = chain
                probes[id] = probe
                exitTypes[id] = profiles.get(topFirst.last())?.type.orEmpty()
                candidates.add(TestCandidate(id))
            }
            var pathValid = true
            for (i in hops.indices) {
                if (i in invalidHops) {
                    pathValid = false
                    continue
                }
                if (i > 0) addProbe(listOf(hops[i]), ChainStepProbe(i, alone = true))
                if (pathValid) addProbe(hops.subList(0, i + 1), ChainStepProbe(i, alone = false))
            }
            if (hasLanding) {
                addProbe(listOf(landing), ChainStepProbe(hops.size, alone = true))
                if (pathValid) addProbe(hops + landing, ChainStepProbe(hops.size, alone = false))
            }
            if (candidates.isEmpty()) return ChainStepBuild(invalidHops = invalidHops, hasLanding = hasLanding)

            val synthetic = object : ProfileProvider {
                override fun get(id: Long): Outbound? = overrides[id] ?: profiles.get(id)

                override fun groupOf(id: Long): ProfileGroup? = profiles.groupOf(id)
            }
            val build = ConfigGenerator(
                profiles = synthetic, settings = settings, buildContext = buildContext, routing = routing, clock = clock,
            ).buildTestLeased(candidates, lease, TestBuildOptions(chainPrefix = "step", validate = false))
            if (!build.ok) return ChainStepBuild(error = build.error.orEmpty(), invalidHops = invalidHops, hasLanding = hasLanding)
            val tagToProbe = LinkedHashMap<String, ChainStepProbe>()
            val vpnEndpointTags = ArrayList<String>()
            for ((tag, id) in build.tagToProfileId) {
                probes[id]?.let { tagToProbe[tag] = it }
                val exitType = exitTypes[id]
                if (exitType == "openvpn" || exitType == "openconnect" || exitType == "ikev2") vpnEndpointTags.add(tag)
            }
            return ChainStepBuild("", build, tagToProbe, invalidHops, vpnEndpointTags, hasLanding)
        } finally {
            if (ports == null) lease.close()
        }
    }

    private fun buildTestLeased(
        candidates: List<TestCandidate>, ports: PortLease, options: TestBuildOptions = TestBuildOptions.DEFAULT,
    ): GeneratedConfig {
        val ctx = buildContext.copy(buildingTestConfig = true)
        val state = BuildState(forTest = true, ports)
        val chains = ChainBuilder(profiles, ctx, state)
        // The DNS section comes before the chains here, so their ECH query names are collected up front (:2714-2719).
        for (candidate in candidates) {
            for (hopId in chains.unwrapChain(candidate.id)) profiles.get(hopId)?.let { state.collectEchQueryName(it) }
        }
        buildDnsSection(state, useDnsObj = false)
        buildLogSection(state)
        buildCertificateSection(state)
        buildNtpSection(state)

        val outboundTags = ArrayList<String>()
        val tagToProfileId = LinkedHashMap<String, Long>()
        val fullConfigs = LinkedHashMap<Long, String>()
        val xrayFullConfigs = ArrayList<String>()
        val sharedXrayFullBridges = HashMap<Long, BridgeConfig>()
        val skipped = LinkedHashMap<Long, String>()

        // A repeated candidate would repeat its id-derived tags.
        val resolved = candidates.distinctBy { it.id }.map { it to profiles.get(it.id) }
        var xrayCount = 0
        var chainCount = 0
        for ((_, outbound) in resolved) {
            if (outbound == null) continue
            if (outbound.isXray(ctx)) xrayCount++
            if (outbound.type == "chain") chainCount++
        }
        // Reserved in one batch so no two candidates collide; every chain is assumed to transition twice (:2553-2554).
        val xrayPorts = ports.reserve(xrayCount + 2 * chainCount)
        var xrayPortIdx = 0
        var suffix = 1

        for ((candidate, outbound) in resolved) {
            val id = candidate.id
            if (outbound == null) {
                skipped[id] = "Profile does not exist"
                continue
            }
            val skipReason = classifyTestCandidate(outbound)
            if (skipReason != null) {
                skipped[id] = skipReason
                continue
            }
            if (outbound.invalid) {
                skipped[id] = "Unsupported profile type: ${outbound.type}"
                continue
            }
            if (outbound.isXrayFullConfig()) {
                val invalid = if (options.validate) chains.candidateError(listOf(id)) else ""
                if (invalid.isNotEmpty()) {
                    skipped[id] = invalid
                    continue
                }
                // The single xrayConfig slot is drained per full config so they all share one sing-box.
                val mark = ChainBuildMark(state)
                val tag = chains.buildOutboundChain(ChainRequest(listOf(id), prefix = "${Tags.TEST_XRAY_FULL_PREFIX}-$id"))
                if (state.failed) {
                    if (!options.validate) return GeneratedConfig.failure(state.error)
                    skipped[id] = state.error
                    mark.rollback()
                    continue
                }
                if (!state.isXrayNeeded || state.xrayConfig.isEmpty()) {
                    skipped[id] = "Custom Xray full config produced no Xray config"
                    mark.rollback()
                    continue
                }
                xrayFullConfigs.add(state.xrayConfig.toCompact())
                state.xrayConfig = JsonObject()
                state.isXrayNeeded = false
                outboundTags.add(tag)
                tagToProfileId[tag] = id
                continue
            }
            val customCandidate = TypeAccess.asCustom(outbound)
            if (customCandidate != null && customCandidate.isFullConfig()) {
                // Passed through as its own config with the inbounds emptied (:2606-2612).
                val obj = customCandidate.configObject()
                obj["inbounds"] = JsonArray()
                fullConfigs[id] = obj.toCompact()
                continue
            }
            val hopIds = ArrayList<Long>()
            if (candidate.landingProxyId > 0) hopIds.add(candidate.landingProxyId)
            hopIds.addAll(chains.unwrapChain(id))
            if (candidate.frontProxyId > 0) hopIds.add(candidate.frontProxyId)
            val origin = HopOrigin(outbound, listOf(ChainGroup(candidate.groupName, candidate.landingProxyId, candidate.frontProxyId)))
            val invalid = if (options.validate) chains.candidateError(hopIds, origin) else ""
            if (invalid.isNotEmpty()) {
                skipped[id] = invalid
                continue
            }
            var singToXrayPort = -1
            var xrayToSingPort = -1
            if (outbound.isXray(ctx)) singToXrayPort = xrayPorts[xrayPortIdx++]
            if (outbound.type == "chain") {
                singToXrayPort = xrayPorts[xrayPortIdx++]
                xrayToSingPort = xrayPorts[xrayPortIdx++]
            }
            val terminalHopId = hopIds.lastOrNull()
            val sharedBridge = terminalHopId?.let { sharedXrayFullBridges[it] }
            val mark = ChainBuildMark(state)
            val tag = chains.buildOutboundChain(
                ChainRequest(
                    hopIds, options.chainPrefix?.let { hopTag(it, suffix) } ?: "${Tags.TEST_CHAIN_PREFIX}-$id",
                    singToXrayPort = singToXrayPort, xrayToSingPort = xrayToSingPort,
                    sharedXrayFullBridge = sharedBridge, origin = origin,
                ),
            )
            // skipFailedBuild (generate.cpp): a profile whose chain fails halfway is reported failed; the rest still test.
            if (state.failed) {
                if (!options.validate) return GeneratedConfig.failure(state.error)
                skipped[id] = state.error
                mark.rollback()
                suffix++
                continue
            }
            // Share one Xray full config instance per front-proxy profile across the batch instead of overwriting state.xrayConfig.
            val createdXrayFullBridge = state.lastXrayFullBridge
            if (createdXrayFullBridge != null && sharedBridge == null && terminalHopId != null) {
                if (!state.isXrayNeeded || state.xrayConfig.isEmpty()) {
                    if (!options.validate) return GeneratedConfig.failure("Custom Xray full config produced no Xray config")
                    skipped[id] = "Custom Xray full config produced no Xray config"
                    mark.rollback()
                    suffix++
                    continue
                }
                xrayFullConfigs.add(state.xrayConfig.toCompact())
                state.xrayConfig = JsonObject()
                state.isXrayNeeded = false
                sharedXrayFullBridges[terminalHopId] = createdXrayFullBridge
            }
            outboundTags.add(tag)
            tagToProfileId[tag] = id
            suffix++
        }

        buildXrayConfig(state)
        if (state.failed) return GeneratedConfig.failure(state.error)
        state.outbounds.add(jsonObjectOf("type" to "direct", "tag" to Tags.DIRECT))
        state.coreConfig["outbounds"] = state.outbounds
        state.coreConfig["endpoints"] = state.endpoints
        addByeDpiResolver(state)
        val mismatch = state.bridgeIngressMismatch()
        if (mismatch.isNotEmpty()) return GeneratedConfig.failure(mismatch)
        val inbounds = JsonArray()
        val routeRules = JsonArray()
        // There is no route.final here, so an unrouted bridge would exit through the batch's first outbound.
        for (i in state.xrayToSingBridges.indices) {
            val bridge = state.xrayToSingBridges[i]
            val inboundTag = "${Tags.BRIDGE_PREFIX}-${bridge.port}"
            inbounds.add(socksBridgeInbound(inboundTag, bridge))
            routeRules.add(jsonObjectOf("inbound" to inboundTag, "action" to "route", "outbound" to state.singIngressTags[i]))
        }
        val xrayDnsStrategy = if (state.isXrayNeeded || xrayFullConfigs.isNotEmpty()) ctx.xrayOutboundDomainStrategy() else ""
        // A running tun owns the OS resolver, so the sidecar resolves against the probe box's dns-direct instead.
        val route = jsonObjectOf(
            "auto_detect_interface" to true,
            "default_domain_resolver" to directDomainResolver(ctx),
        )
        if (routeRules.isNotEmpty()) route["rules"] = routeRules
        state.coreConfig["route"] = route
        state.coreConfig["inbounds"] = inbounds

        return GeneratedConfig(
            coreConfig = state.coreConfig.toCompact(),
            xrayConfig = if (state.isXrayNeeded) state.xrayConfig.toCompact() else null,
            needXray = state.isXrayNeeded,
            xrayDnsStrategy = xrayDnsStrategy,
            xrayFullConfigs = xrayFullConfigs,
            outboundTags = outboundTags,
            tagToProfileId = tagToProfileId,
            fullConfigs = fullConfigs,
            skipped = skipped,
            tunIPv4Cidr = null,
            error = null,
        )
    }

    /** classifyTestCandidate (:2236-2259): the skip reason, or null when the candidate is built. */
    private fun classifyTestCandidate(outbound: Outbound): String? {
        if (outbound.type == "trojan" && outbound.name.contains("\u23F3") &&
            Regex("""[0-9]{2}\.[0-9]{2}--[0-9]{4}\.[0-9]{2}\.[0-9]{2}\.time""").matches(outbound.server)
        ) return "Skipping subscription timestamp"
        if (outbound.isExtraCore()) return "Skipping extra-core conf"
        if (outbound.isXrayFullConfig()) return null
        if (outbound.type == "chain") {
            for (hopId in TypeAccess.chainHops(outbound)) {
                val hop = profiles.get(hopId) ?: continue
                if (hop.isExtraCore() || hop.isXrayFullConfig()) {
                    return "Skipping chain with terminal (extra-core or Xray full config) hop (cannot test)"
                }
                if (hop.type == "autoselector") return "Skipping chain with an auto selector hop (test its members instead)"
            }
            return null
        }
        if (outbound.type == "tailscale") return "Skipping Tailscale conf"
        if (outbound.type == "autoselector") return "Skipping auto selector conf (test its members instead)"
        return null
    }

    // ------------------------------------------------------------------------------------------------ sections

    /** buildLogSection (:757-759). */
    private fun buildLogSection(state: BuildState) {
        state.coreConfig["log"] = jsonObjectOf("level" to settings.logLevel)
    }

    /** buildLxSection: root `lx` tuning block (LXOptions in sing-box.json), emitted only when non-empty. */
    private fun buildLxSection(state: BuildState) {
        if (state.forTest) return
        val lx = if (settings.lxCustomJson.isNotBlank()) {
            JsonInput.parseObject(settings.lxCustomJson).copy()
        } else {
            JsonObject()
        }

        val wgIdle = (lx["wg"] as? JsonObject)?.get("idle") as? JsonObject ?: JsonObject()
        val suspend = validDuration(settings.lxWgIdleSuspend)
        val teardown = validDuration(settings.lxWgIdleTeardown)
        if (suspend.isNotEmpty()) wgIdle["suspend"] = suspend
        if (teardown.isNotEmpty()) wgIdle["teardown"] = teardown
        if (settings.lxWgLazyBuild) wgIdle["lazy_build"] = true

        val wg = (lx["wg"] as? JsonObject)?.copy() ?: JsonObject()
        if (wgIdle.isNotEmpty()) wg["idle"] = wgIdle
        if (settings.lxWgConnectedSocket) wg["connected_socket"] = true
        if (wg.isNotEmpty()) lx["wg"] = wg

        val masqueIdle = validDuration(settings.lxMasqueIdleTimeout)
        if (masqueIdle.isNotEmpty()) {
            val masque = (lx["masque"] as? JsonObject)?.copy() ?: JsonObject()
            masque["idle_timeout"] = masqueIdle
            lx["masque"] = masque
        }

        val ttIdle = validDuration(settings.lxTrustTunnelIdleTimeout)
        if (ttIdle.isNotEmpty()) {
            val tt = (lx["trusttunnel"] as? JsonObject)?.copy() ?: JsonObject()
            tt["idle_timeout"] = ttIdle
            lx["trusttunnel"] = tt
        }

        if (settings.lxSniffGuardTlsMethod.isNotEmpty()) {
            val sg = (lx["sniff_guard"] as? JsonObject)?.copy() ?: JsonObject()
            val tls = (sg["tls"] as? JsonObject)?.copy() ?: JsonObject()
            tls["method"] = settings.lxSniffGuardTlsMethod
            sg["tls"] = tls
            lx["sniff_guard"] = sg
        }

        if (settings.lxFastFail && settings.vpnMode && settings.ipv6Enabled && !lx.contains("fast_fail")) {
            lx["fast_fail"] = jsonObjectOf(
                "auto" to jsonObjectOf("ip_version" to true, "allowed_ips" to false, "network" to false),
                "ipv6_only" to true,
                "ipv6_probe" to jsonObjectOf("confirmed_only" to true),
            )
        }
        if (lx.isNotEmpty()) state.coreConfig["lx"] = lx
    }

    /** buildNTPSection (:761-771). */
    private fun buildNtpSection(state: BuildState) {
        if (!settings.ntpEnabled) return
        state.coreConfig["ntp"] = jsonObjectOf(
            "enabled" to true,
            "server" to settings.ntpServer,
            "server_port" to settings.ntpServerPort,
            "interval" to settings.ntpInterval,
            "detour" to if (settings.ntpOutbound == Tags.PROXY && !state.forTest) Tags.PROXY else Tags.DIRECT,
        )
    }

    /** buildCertificateSection (:773-776). */
    private fun buildCertificateSection(state: BuildState) {
        state.coreConfig["certificate"] = jsonObjectOf("store" to if (settings.useMozillaCerts) "mozilla" else "system")
    }

    /**
     * buildInboundSection (:1118-1210): dns-in, mixed-in, tun-in (tproxy-in in Root mode without an interface), then
     * the custom inbounds; bridges come later.
     */
    private fun buildInboundSection(state: BuildState) {
        if (state.forTest) return
        val inbounds = JsonArray()
        inbounds.add(jsonObjectOf("tag" to Tags.DNS_IN, "type" to "direct", "listen" to "127.0.0.1", "listen_port" to settings.dnsInPort))
        if (settings.mixedInboundEnabled) {
            val mixed = jsonObjectOf(
                "tag" to Tags.MIXED_IN,
                "type" to "mixed",
                "listen" to settings.mixedListen,
                "listen_port" to settings.mixedPort,
            )
            if (settings.mixedAuth) {
                mixed["users"] = JsonArray.of(jsonObjectOf("username" to settings.mixedUsername, "password" to settings.mixedPassword))
            }
            inbounds.add(mixed)
        }
        if (settings.shareSocksInboundEnabled) {
            inbounds.add(
                jsonObjectOf(
                    "tag" to Tags.SHARE_SOCKS_IN,
                    "type" to "socks",
                    "listen" to "127.0.0.1",
                    "listen_port" to settings.shareSocksPort,
                )
            )
        }
        if (settings.tproxyInboundEnabled && settings.tproxyInboundPort in 1..65535) {
            val tproxy = jsonObjectOf(
                "tag" to Tags.TPROXY_IN,
                "type" to "tproxy",
                "listen" to settings.mixedListen,
                "listen_port" to settings.tproxyInboundPort,
            )
            if (settings.tproxyInboundNetwork.isNotEmpty()) {
                tproxy["network"] = settings.tproxyInboundNetwork
            }
            inbounds.add(tproxy)
        }
        if (settings.redirectInboundEnabled && settings.redirectInboundPort in 1..65535) {
            inbounds.add(
                jsonObjectOf(
                    "tag" to Tags.REDIRECT_IN,
                    "type" to "redirect",
                    "listen" to settings.mixedListen,
                    "listen_port" to settings.redirectInboundPort,
                )
            )
        }
        if (settings.vpnMode) {
            if (settings.perAppEnabled && !settings.perAppBypass && settings.perAppPackages.none { it.isNotBlank() }) {
                state.error = vtr(R.string.vpn_app_list_no_installed)
                return
            }
            if (settings.tproxyRoot) buildTproxyInbound(state)?.let { inbounds.add(it) }
            else inbounds.add(buildTunInbound(state))
        }
        for (item in JsonInput.parseObject(settings.customInboundJson).array("inbounds")) inbounds.add(item)
        state.coreConfig["inbounds"] = inbounds
    }

    /**
     * Root mode without an interface: the root helper TPROXYs the captured traffic into this listener, which takes the
     * tun's place in the rules. Its port is leased with the bridge ports, a free one each start.
     */
    private fun buildTproxyInbound(state: BuildState): JsonObject? {
        val port = state.ports.reserve(1, "::")[0].takeIf { it > 0 } ?: state.ports.reserve(1, "0.0.0.0")[0]
        if (port <= 0) {
            state.error = "No free port for the TPROXY inbound"
            return null
        }
        return jsonObjectOf("tag" to Tags.TPROXY_IN, "type" to ROOT_TPROXY_TYPE, "listen" to "::", "listen_port" to port)
    }

    /**
     * The tun inbound of :1141-1180 with the Android field set of design §2.4: no interface_name (the platform opens
     * the device), auto_redirect only for VPN + root (root runs it for the platform), per-app package lists instead of
     * uid rules, the opt-in system HTTP proxy handed to the VpnService builder through `platform.http_proxy`, and an
     * explicit 1.14 `dns_mode`. No `stack`: sing-tun's default, as on the desktop, except for Root mode's tun without
     * an address.
     */
    private fun buildTunInbound(state: BuildState): JsonObject {
        val tun = JsonObject()
        tun["tag"] = Tags.TUN_IN
        tun["type"] = "tun"
        // Fixed placeholder skips sing-tun.CalculateInterfaceName -> net.Interfaces() -> bind(AF_NETLINK),
        // which Android 11+ SELinux blocks; VpnService.Builder opens the real tunX FD independently.
        tun["interface_name"] = "tun0"
        tun["auto_route"] = true
        if (settings.vpnRedirect) tun["auto_redirect"] = true
        tun["mtu"] = if (settings.hiddenRootTun) ROOT_HIDDEN_TUN_MTU else settings.tunMtu
        tun["strict_route"] = settings.tunStrictRoute
        // External plugin binaries run under V4War's UID, which VpnService excludes from TUN; likewise Per-App
        // bypass containing V4War or Per-App include omitting V4War keeps V4War outside TUN. The kernel-backed
        // system/mixed TCP listener drops SYN-ACKs across that UID boundary, so force pure-userspace gvisor stack.
        val packages = perAppList()
        val ownPkg = settings.ownPackageName
        val selfExcludedByPerApp = settings.perAppEnabled && packages.isNotEmpty() && ownPkg.isNotEmpty() && when {
            settings.perAppBypass -> packages.any { it == ownPkg }
            else -> settings.mixedInboundEnabled && packages.none { it == ownPkg }
        }
        val excludesSelf = state.usesExternalPlugin || selfExcludedByPerApp
        val effectiveStack = when {
            settings.hiddenRootTun || excludesSelf -> "gvisor"
            settings.tunStack.isNotEmpty() -> settings.tunStack
            else -> ""
        }
        if (effectiveStack.isNotEmpty()) tun["stack"] = effectiveStack
        state.tunIPv4Cidr = settings.tunIPv4Cidr
        val address = JsonArray.of(settings.tunIPv4Cidr)
        if (settings.ipv6Enabled) address.add(settings.tunIPv6Cidr)
        tun["address"] = address
        tun["route_exclude_address"] = JsonArray().also { array -> routeExcludeAddresses(state).forEach { array.add(it) } }
        // hijack (the 1.14 default, spelled out): OpenTun receives the tun's derived DNS address for the VPN builder
        // and connections to it are hijacked into the DNS module; "disabled" would leave apps on the LAN resolver,
        // which the bypassed private ranges keep outside the tun (fork docs/configuration/inbound/tun.md, dns_mode).
        tun["dns_mode"] = "hijack"
        if (packages.isNotEmpty()) {
            tun[if (settings.perAppBypass) "exclude_package" else "include_package"] = JsonValues.stringArray(packages)
        }
        // ProxyInfo carries no credentials: apps would only get 407 from a mixed inbound with users.
        if (!settings.rootMode && settings.mixedInboundEnabled && settings.httpProxyEnabled && !settings.mixedAuth) {
            val httpProxy = jsonObjectOf("enabled" to true, "server" to "127.0.0.1", "server_port" to settings.mixedPort)
            val bypass = JsonValues.stringArray(settings.httpProxyBypassDomains.map { it.trim() })
            if (bypass.isNotEmpty()) httpProxy["bypass_domain"] = bypass
            tun["platform"] = jsonObjectOf("http_proxy" to httpProxy)
        }
        return tun
    }

    /** The inbound of the platform's captured traffic: tun-in, or tproxy-in in Root mode without an interface. */
    private val captureInbound: String get() = if (settings.tproxyRoot) Tags.TPROXY_IN else Tags.TUN_IN

    /** The per-app packages, empty while the per-app mode is off. */
    private fun perAppList(): List<String> =
        if (settings.perAppEnabled) settings.perAppPackages.map { it.trim() }.filter { it.isNotEmpty() } else emptyList()

    /** An app outside the per-app choice still gets into the tun by binding a socket to it. */
    private fun excludedAppsRule(): JsonObject? {
        val packages = perAppList()
        if (!settings.blockExcludedApps || packages.isEmpty() || !settings.vpnMode || settings.tproxyRoot) return null
        val parts = JsonArray.of(jsonObjectOf("inbound" to Tags.TUN_IN, "network" to JsonArray.of("tcp", "udp")))
        val anyApp = JsonArray.of(".*")
        when {
            settings.excludedAppsUnidentified -> parts.add(jsonObjectOf("package_name_regex" to anyApp, "invert" to true))
            settings.perAppBypass -> parts.add(jsonObjectOf("package_name" to JsonValues.stringArray(packages)))
            else -> {
                parts.add(jsonObjectOf("package_name_regex" to anyApp))
                val inside = if (settings.ownPackageName.isNotEmpty()) packages + settings.ownPackageName else packages
                parts.add(jsonObjectOf("package_name" to JsonValues.stringArray(inside), "invert" to true))
            }
        }
        if (settings.strictPrivateDns) parts.add(jsonObjectOf("network" to "tcp", "port" to 853, "invert" to true))
        return jsonObjectOf("type" to "logical", "mode" to "and", "rules" to parts, "action" to "reject")
    }

    /**
     * route_exclude_address (:1158-1178): loopback, broadcast and the bypassed private ranges while the bypass is on,
     * plus the direct ip_cidr values with enable_tun_routing. Never route_exclude_address_set: the Android tun ignores
     * address sets (D13). The desktop cuts the tun subnet out only on macOS; Android needs it too, since the tun DNS
     * address (tun address + 1) lies in 172.16.0.0/12 and an excluded one takes every query out of the tunnel (D13).
     */
    private fun routeExcludeAddresses(state: BuildState, tunSubnets: Boolean = true): List<String> {
        val pre = state.prerequisites
        var excluded: List<String> = ArrayList<String>().apply {
            if (settings.bypassLan) {
                add("127.0.0.0/8")
                add("255.255.255.255/32")
                addAll(pre.bypassedPrivateRanges)
            }
            // The kill switch lets nothing out around the tun and the core, so direct IPs reach the direct outbound (#2100).
            if (settings.enableTunRouting && !settings.killSwitch) {
                addAll(pre.directIpCidrs)
            }
        }
        if (!tunSubnets) return excluded
        excluded = Cidrs.subtract(excluded, settings.tunIPv4Cidr)
        if (settings.ipv6Enabled) excluded = Cidrs.subtract(excluded, settings.tunIPv6Cidr)
        return excluded
    }

    /**
     * buildOutboundsSection (:1795-1911): the main chain (WARP in front of it with enable_warp), the auto-selector
     * group, or a chain built around its auto-selector hop ([selectorHop], planned by [plan]), one chain per route
     * outbound, then bridges and `direct`. [origin] names a deleted hop of the main and route chains.
     */
    private fun buildOutboundsSection(
        state: BuildState, chains: ChainBuilder, reads: ProfileProvider, profile: Outbound, profileId: Long,
        landingProxyId: Long, frontProxyId: Long, plan: AutoSelectorPlan?, selectorHop: Pair<Long, AutoSelector>?,
        origin: HopOrigin,
    ) {
        val warpWrap = settings.enableWarp
        if (profile is AutoSelector && plan != null) {
            // With WARP in front every member sits behind the single `proxy`-tagged WARP outbound, so the group takes warp-bypass.
            val request = SelectorGroupRequest(if (warpWrap) Tags.WARP_BYPASS else Tags.PROXY, landsOnProxy = warpWrap)
            buildAutoSelectorGroup(state, chains, reads, profile, profileId, plan, request)
            if (state.failed) return
            if (warpWrap) {
                buildWarpInFrontOfSelector(state)
                if (state.failed) return
            }
        } else if (selectorHop != null && plan != null) {
            buildChainAroundSelector(
                state, chains, reads, profile, selectorHop.first, selectorHop.second, plan, landingProxyId, frontProxyId, warpWrap, origin,
            )
            if (state.failed) return
        } else {
            // Exit first: the landing proxy becomes "proxy", the stored chain list is reversed, the front proxy is dialed directly.
            val hopIds = ArrayList<Long>()
            if (landingProxyId > 0) hopIds.add(landingProxyId)
            if (profile.type == "chain") {
                hopIds.addAll(TypeAccess.chainHops(profile).asReversed())
            } else hopIds.add(profileId)
            if (frontProxyId > 0) hopIds.add(frontProxyId)
            if (hopIds.isEmpty()) {
                state.error = "The chain has no hops"
                return
            }
            if (warpWrap) hopIds.add(0, WarpHop.PROFILE_ID)
            chains.buildOutboundChain(
                ChainRequest(hopIds, Tags.MAIN_CHAIN_PREFIX, includeProxy = true, warpWrap = warpWrap, origin = origin),
            )
            if (state.failed) return
        }

        var routeSuffix = 0
        for (routeGroup in state.prerequisites.routeOutboundGroups) {
            // missingHopError asks the started profile's group first, then the others, among them this outbound's own.
            val routeOrigin = routeGroup.group?.let { HopOrigin(origin.profile, origin.groups + it) } ?: origin
            val hopIds = routeGroup.hopIds
            chains.buildOutboundChain(
                ChainRequest(hopIds, Tags.ROUTE_CHAIN_PREFIX, link = hopIds.size > 1, startSuffix = routeSuffix, origin = routeOrigin),
            )
            if (state.failed) return
            routeSuffix += chains.expandedSize(hopIds)
        }

        // The Xray -> sing-box bridges of the main and the route chains alike, hence after every chain.
        val mismatch = state.bridgeIngressMismatch()
        if (mismatch.isNotEmpty()) {
            state.error = mismatch
            return
        }
        val inbounds = state.coreConfig.array("inbounds")
        for (i in state.xrayToSingBridges.indices) {
            inbounds.add(socksBridgeInbound(bridgeTagFor(state.singIngressTags, i), state.xrayToSingBridges[i]))
        }
        state.coreConfig["inbounds"] = inbounds

        state.outbounds.add(jsonObjectOf("type" to "direct", "tag" to Tags.DIRECT))
        state.coreConfig["endpoints"] = state.endpoints
        state.coreConfig["outbounds"] = state.outbounds
    }

    /** SelectorGroupRequest (generate.cpp) without the traffic crediting, which the service derives from [AutoSelectorBuild]. */
    private class SelectorGroupRequest(
        val groupTag: String,
        /** Every member dials through this outbound; empty when they are dialed directly. */
        val upstreamTag: String = "",
        val upstreamResolvesViaDns: Boolean = false,
        /** Bytes land on WARP or the exit hops rather than on a member. */
        val landsOnProxy: Boolean = false,
    ) {
        /** Set when a member's outermost hop looks hostnames up via DNS rules. */
        var headsResolveViaDns = false
    }

    /**
     * buildChainAroundSelector (generate.cpp): a chain with an auto-selector hop. The hops above the selector and the
     * group's front proxy are built once as `upstream-<n>`, which every member's chain detours into; the hops below it,
     * the group's landing proxy and WARP are the main chain, whose last hop detours into the group. The group is
     * `auto-selector`, or `proxy` / `warp-bypass` when nothing but WARP is below it.
     */
    private fun buildChainAroundSelector(
        state: BuildState, chains: ChainBuilder, reads: ProfileProvider, chain: Outbound, selectorId: Long,
        selector: AutoSelector, plan: AutoSelectorPlan, landingProxyId: Long, frontProxyId: Long, warpWrap: Boolean,
        origin: HopOrigin,
    ) {
        val list = TypeAccess.chainHops(chain)
        val at = list.indexOf(selectorId)
        val exitIds = ArrayList<Long>()
        if (warpWrap) exitIds.add(WarpHop.PROFILE_ID)
        if (landingProxyId > 0) exitIds.add(landingProxyId)
        for (i in list.size - 1 downTo at + 1) exitIds.add(list[i])
        val upstreamIds = ArrayList<Long>()
        for (i in at - 1 downTo 0) upstreamIds.add(list[i])
        if (frontProxyId > 0) upstreamIds.add(frontProxyId)

        for (id in exitIds + upstreamIds) {
            if (id == WarpHop.PROFILE_ID) continue
            val hop = reads.get(id)
            if (hop == null) {
                state.error = chains.missingHopError(id, origin)
                return
            }
            if (hop.type == "autoselector") {
                state.error = vtr(R.string.validation_chain_selector_twice)
                return
            }
            if (hop.isExtraCore() || TypeAccess.isCustomFullConfig(hop) || hop.isXrayFullConfig()) {
                state.error = vtr(R.string.validation_chain_selector_custom)
                return
            }
            if (hop.isLocalSocksPlugin() && id in exitIds) {
                state.error = vtr(R.string.validation_chain_plugin_entry_only)
                return
            }
        }

        var upstreamTag = ""
        var upstreamResolvesViaDns = false
        if (upstreamIds.isNotEmpty()) {
            upstreamTag = chains.buildOutboundChain(ChainRequest(upstreamIds, Tags.SELECTOR_UPSTREAM_PREFIX, origin = origin))
            if (state.failed) return
            upstreamResolvesViaDns = reads.get(upstreamIds.first())?.let(chains::resolvesHostnamesViaDnsRules) == true
        }

        val onlyWarp = exitIds == listOf(WarpHop.PROFILE_ID)
        val groupTag = when {
            exitIds.isEmpty() -> Tags.PROXY
            onlyWarp -> Tags.WARP_BYPASS
            else -> Tags.CHAIN_SELECTOR
        }
        val request = SelectorGroupRequest(groupTag, upstreamTag, upstreamResolvesViaDns, landsOnProxy = exitIds.isNotEmpty())
        buildAutoSelectorGroup(state, chains, reads, selector, selectorId, plan, request)
        if (state.failed || exitIds.isEmpty()) return
        chains.buildOutboundChain(
            ChainRequest(
                exitIds, Tags.MAIN_CHAIN_PREFIX, includeProxy = true, warpWrap = warpWrap, origin = origin,
                tailDetour = groupTag, tailResolvesViaDns = request.headsResolveViaDns,
            ),
        )
    }

    /**
     * buildAutoSelectorGroup (:1622-1776): per member of the plan's build a chain `[landing?, member, front?]` with
     * the landing / front proxy of the member's own group ([AutoSelectorPlan.groupOf]) under `pool-<i>` (ingress
     * `pool-<i>-0`) with the bridge ports reserved in one batch, custom Xray full configs drained
     * into their own instances, then the core `auto-selector` outbound [SelectorGroupRequest.groupTag] over the
     * members with the warm health of fresh results and the pin. Through an upstream every member chain detours into
     * it, the members it cannot reach are left out, and no warm health is passed on.
     */
    private fun buildAutoSelectorGroup(
        state: BuildState, chains: ChainBuilder, reads: ProfileProvider, selector: AutoSelector, selectorId: Long,
        plan: AutoSelectorPlan, request: SelectorGroupRequest,
    ) {
        if (!plan.ok) {
            state.error = plan.error
            return
        }
        val groupTag = request.groupTag
        val viaUpstream = request.upstreamTag.isNotEmpty()

        class PlannedMember(val member: SelectorMember, val hopIds: List<Long>, val bridges: MemberBridges, val origin: HopOrigin)

        // One member the core rejects fails the whole group's start, so drop it instead.
        val rejected = rejectedMembers(chains, reads, plan.build)
        val plannedMembers = ArrayList<PlannedMember>()
        var bridgeCount = 0
        var unfitForUpstream = 0
        for (id in plan.build) {
            if (id in rejected) continue
            val member = plan.member(id) ?: continue
            val memberGroup = plan.groupOf(id) ?: continue
            if (reads.get(id) == null) continue
            val hopIds = ArrayList<Long>()
            if (memberGroup.landingProxyId > 0) hopIds.add(memberGroup.landingProxyId)
            hopIds.add(id)
            if (memberGroup.frontProxyId > 0) hopIds.add(memberGroup.frontProxyId)
            if (viaUpstream && !chains.fitsBeforeUpstream(hopIds)) {
                unfitForUpstream++
                continue
            }
            if (reads.get(hopIds.first())?.let(chains::resolvesHostnamesViaDnsRules) == true) request.headsResolveViaDns = true
            val bridges = chains.bridgesFor(hopIds, viaUpstream)
            bridgeCount += bridges.count
            val origin = HopOrigin(selector, listOf(ChainGroup(memberGroup.name, memberGroup.landingProxyId, memberGroup.frontProxyId)))
            plannedMembers.add(PlannedMember(member, hopIds, bridges, origin))
        }
        if (unfitForUpstream > 0) {
            Logs.w(
                "[Auto selector] Left out $unfitForUpstream profile(s) that cannot be reached through the hops in front of the " +
                    "selector (custom Xray configs, or too many switches between sing-box and Xray).",
            )
        }
        // One batch for every member: reserving per member can deal the same port twice.
        val bridgePorts = state.ports.reserve(bridgeCount)
        var portIdx = 0

        val memberTags = JsonArray()
        val members = LinkedHashMap<String, Long>()
        var pinnedTag = ""
        for ((idx, planned) in plannedMembers.withIndex()) {
            val bridges = planned.bridges
            val tag = chains.buildOutboundChain(
                ChainRequest(
                    planned.hopIds,
                    hopTag(Tags.POOL_CHAIN_PREFIX, idx),
                    singToXrayPort = if (bridges.singToXray) bridgePorts[portIdx++] else -1,
                    xrayToSingPort = if (bridges.xrayToSing) bridgePorts[portIdx++] else -1,
                    xrayFullConfigPort = if (bridges.xrayFullConfig) bridgePorts[portIdx++] else -1,
                    soleXrayInbound = bridges.xrayFullConfig,
                    origin = planned.origin,
                    tailDetour = request.upstreamTag,
                    tailResolvesViaDns = request.upstreamResolvesViaDns,
                ),
            )
            if (state.failed) return
            // buildOutboundChain has one Xray config slot; drain it per member.
            if (bridges.xrayFullConfig) {
                if (state.xrayConfig.isEmpty()) {
                    state.error = "Custom Xray full config member produced no Xray config"
                    return
                }
                state.xrayFullConfigs.add(state.xrayConfig.toCompact())
                state.xrayConfig = JsonObject()
                state.isXrayNeeded = false
            }
            val member = planned.member
            memberTags.add(tag)
            members[tag] = member.id
            if (member.id == selector.pinnedID) pinnedTag = tag
        }
        if (memberTags.isEmpty()) {
            state.error = "Auto selector produced no usable members"
            return
        }

        val autoTag = AutoSelectorBuild.urlTestTag(groupTag)
        val urlTestGroup = jsonObjectOf(
            "type" to "urltest",
            "tag" to autoTag,
            "outbounds" to memberTags,
            "url" to selector.testURL.ifEmpty { settings.testUrl },
            "interval" to "${selector.intervalSec}s",
            "interrupt_exist_connections" to selector.interruptOnSwitch,
        )
        val mode = selector.urltestMode.ifEmpty { "fastest" }
        urlTestGroup["mode"] = mode
        if (mode == "fastest") {
            if (selector.toleranceHold) {
                urlTestGroup["tolerance"] = false
            } else if (selector.toleranceMs > 0) {
                urlTestGroup["tolerance"] = selector.toleranceMs
            }
        }
        if (mode == "balancer") {
            val balancerObj = jsonObjectOf(
                "pool" to selector.balancerPool.coerceAtLeast(1),
                "pool_tolerance" to selector.balancerPoolToleranceMs.coerceAtLeast(0),
                "sticky_hash" to JsonArray().also { arr ->
                    selector.balancerStickyHash.map { it.trim() }.filter { it.isNotEmpty() }.forEach { arr.add(it) }
                },
            )
            urlTestGroup["balancer"] = balancerObj
        }
        val selectorOutbounds = JsonArray().apply {
            add(autoTag)
            for (tag in memberTags) add(tag)
        }
        val selectorGroup = jsonObjectOf(
            "type" to "selector",
            "tag" to groupTag,
            "outbounds" to selectorOutbounds,
            "default" to pinnedTag.ifEmpty { autoTag },
            "interrupt_exist_connections" to selector.interruptOnSwitch,
        )
        state.outbounds.add(urlTestGroup)
        state.outbounds.add(selectorGroup)
        state.autoSelector = AutoSelectorBuild(
            groupTag = groupTag,
            selectorId = selectorId,
            members = members,
            rejected = rejected,
            intervalSec = selector.intervalSec,
            landsOnProxy = request.landsOnProxy,
            tierLabels = if (selector.prioritized) (0..selector.tiers.size).map(selector::tierLabel) else emptyList(),
            upstream = viaUpstream,
        )
    }

    /**
     * invalidProfileIDs (:1602-1620) over the plan's build: every member must pass the structural check of a test
     * candidate (hop scan, Build / BuildXray), and then the core check of [RoutingInput.memberCheck] when one is set.
     */
    private fun rejectedMembers(chains: ChainBuilder, reads: ProfileProvider, ids: List<Long>): Map<Long, String> {
        val rejected = LinkedHashMap<Long, String>()
        val valid = ArrayList<Pair<Long, Outbound>>()
        // A bad global fragment setting is not the member's fault; the desktop's IsValid passes it and the start names it.
        val fragmentError = OutboundChecks.fragmentSettingsError(buildContext)
        for (id in ids) {
            val outbound = reads.get(id) ?: continue
            val error = chains.candidateError(listOf(id))
            if (error.isNotEmpty() && error != fragmentError) rejected[id] = error else valid.add(id to outbound)
        }
        val check = routing.memberCheck ?: return rejected
        if (valid.isNotEmpty()) rejected.putAll(check.rejected(valid, buildContext))
        return rejected
    }

    /** buildWarpInFrontOfSelector (:1779-1792): the group holds warp-bypass, so WARP is `proxy` dialing through it. */
    private fun buildWarpInFrontOfSelector(state: BuildState) {
        val warp = WarpHop.outbound(settings, forceMasqueH2 = !state.proxySupportsUdp)
        val result = warp.buildChecked(buildContext)
        if (!result.ok) {
            state.error += result.error
            return
        }
        val obj = result.json
        obj["tag"] = Tags.PROXY
        obj["detour"] = Tags.WARP_BYPASS
        if (warp.isEndpoint()) state.endpoints.add(obj) else state.outbounds.add(obj)
    }

    /**
     * buildDNSSection (:873-1114) without the Tailscale, tunnel DNS, extra-core and DNS-server hijack rules. The DNS
     * values in [settings] are RouteDns::Current's; a routing profile with its own DNS also overrides the DNS object.
     */
    private fun buildDnsSection(state: BuildState, useDnsObj: Boolean) {
        if (!buildContext.routeOwnsDns && buildContext.useDnsObject && useDnsObj) {
            val dns = JsonInput.parseObject(settings.dnsObject)
            if (settings.deferRuleSets && dns.isArray("rules")) {
                // As in appendDnsRoutingRules; a whole rule goes, since dropping only its rule_set would widen it.
                val rules = JsonArray()
                dns.array("rules").filterNot(::referencesRuleSet).forEach { rules.add(it) }
                dns["rules"] = rules
            }
            state.coreConfig["dns"] = dns
            return
        }
        val servers = JsonArray()
        val rules = JsonArray()
        // Merged in front of `rules` at the end.
        val headRules = JsonArray()
        val race = DnsRace()
        // An empty setting still reaches buildDnsObj, which reports it.
        fun roleAddresses(text: String): List<String> = DnsServers.splitDnsAddresses(text).ifEmpty { listOf(text) }
        val directAddresses = roleAddresses(settings.directDns)
        val useDirectGroup = !state.forTest && settings.dnsGroupEnable && directAddresses.size >= 2
        val directTags = if (useDirectGroup) {
            List(directAddresses.size) { hopTag(Tags.DNS_DIRECT, it) }
        } else {
            dnsRoleTags(Tags.DNS_DIRECT, directAddresses.size)
        }
        race.members[Tags.DNS_DIRECT] = directTags

        if (!state.forTest) {
            val remoteAddresses = roleAddresses(settings.remoteDns)
            val useGroup = settings.dnsGroupEnable && remoteAddresses.size >= 2
            val remoteTags = if (useGroup) {
                List(remoteAddresses.size) { hopTag(Tags.DNS_REMOTE, it) }
            } else {
                dnsRoleTags(Tags.DNS_REMOTE, remoteAddresses.size)
            }
            race.members[Tags.DNS_REMOTE] = remoteTags
            val needsTcpDns = state.proxyUsesXray || !state.proxySupportsUdp
            val proxyIsEmptyDirect = state.outbounds.any { item ->
                val obj = item as? JsonObject ?: return@any false
                obj.string("tag") == Tags.PROXY && obj.string("type") == "direct" && obj.size == 2
            }
            val warpBypassIsEmptyDirect = state.warpBypassDefault && state.outbounds.any { item ->
                val obj = item as? JsonObject ?: return@any false
                obj.string("tag") == Tags.WARP_BYPASS && obj.string("type") == "direct" && obj.size == 2
            }
            val remoteDetour = when {
                proxyIsEmptyDirect || warpBypassIsEmptyDirect -> ""
                state.warpBypassDefault -> Tags.WARP_BYPASS
                else -> Tags.PROXY
            }
            var needRemoteBootstrap = false
            val bootstrapPolicy = settings.remoteDnsBootstrap.trim()
            val explicitLocalBootstrap = bootstrapPolicy.equals("local", ignoreCase = true)
            for ((i, address) in remoteAddresses.withIndex()) {
                var remoteDnsObj = DnsServers.buildDnsObj(address)
                val dnsType = remoteDnsObj.string("type")
                // Xray and TCP-only exits (Tor, DNSTT, MasterDNS, SlipNet, Naive without UoT) cannot carry UDP/QUIC/H3 DNS.
                if (needsTcpDns && (dnsType == "udp" || dnsType == "quic" || dnsType == "h3")) {
                    remoteDnsObj = DnsServers.buildDnsObj(
                        DnsServers.upgradeUdpDnsToDoH(
                            server = remoteDnsObj.string("server"),
                            port = remoteDnsObj.int("server_port"),
                            path = remoteDnsObj.string("path"),
                            scheme = dnsType,
                        ),
                    )
                }
                remoteDnsObj["tag"] = remoteTags[i]
                val remoteHost = remoteDnsObj.string("server").trim()
                val isDomainRemote = remoteHost.isNotEmpty() && !Hosts.isIpAddress(remoteHost)
                if (remoteDetour.isNotEmpty() && isDomainRemote && !explicitLocalBootstrap) {
                    needRemoteBootstrap = true
                    remoteDnsObj["domain_resolver"] = Tags.DNS_REMOTE_BOOTSTRAP
                } else {
                    remoteDnsObj["domain_resolver"] = Tags.DNS_LOCAL
                }
                if (remoteDetour.isNotEmpty()) remoteDnsObj["detour"] = remoteDetour
                servers.add(remoteDnsObj)
            }
            if (needRemoteBootstrap) {
                val bootstrapAddress = resolveIpBootstrapAddress(bootstrapPolicy)
                var bootstrapObj = DnsServers.buildDnsObj(bootstrapAddress)
                val bType = bootstrapObj.string("type")
                if (needsTcpDns && (bType == "udp" || bType == "quic" || bType == "h3")) {
                    bootstrapObj = DnsServers.buildDnsObj(
                        DnsServers.upgradeUdpDnsToDoH(
                            server = bootstrapObj.string("server"),
                            port = bootstrapObj.int("server_port"),
                            path = bootstrapObj.string("path"),
                            scheme = bType,
                        ),
                    )
                }
                bootstrapObj["tag"] = Tags.DNS_REMOTE_BOOTSTRAP
                bootstrapObj["detour"] = remoteDetour
                servers.add(bootstrapObj)
            }
            if (useGroup) {
                val groupMode = settings.dnsGroupMode.ifEmpty { "fastest" }
                val groupServer = jsonObjectOf(
                    "tag" to Tags.DNS_REMOTE,
                    "type" to "group",
                    "servers" to JsonArray.of(*remoteTags.toTypedArray()),
                    "mode" to groupMode,
                )
                if (groupMode == "fastest") {
                    val winTtl = validDuration(settings.dnsGroupWinTtl)
                    if (winTtl.isNotEmpty()) groupServer["win_ttl"] = winTtl
                }
                val errorTtl = validDuration(settings.dnsGroupErrorTtl)
                if (errorTtl.isNotEmpty()) groupServer["error_ttl"] = errorTtl
                servers.add(groupServer)
                race.members[Tags.DNS_REMOTE] = listOf(Tags.DNS_REMOTE)
            }
        }

        for ((i, address) in directAddresses.withIndex()) {
            val directDnsObj = DnsServers.buildDnsObj(address, state.forTest)
            directDnsObj["tag"] = directTags[i]
            directDnsObj["domain_resolver"] = Tags.DNS_LOCAL
            servers.add(directDnsObj)
        }
        if (useDirectGroup) {
            val groupMode = settings.dnsGroupMode.ifEmpty { "fastest" }
            val directGroupServer = jsonObjectOf(
                "tag" to Tags.DNS_DIRECT,
                "type" to "group",
                "servers" to JsonArray.of(*directTags.toTypedArray()),
                "mode" to groupMode,
            )
            if (groupMode == "fastest") {
                val winTtl = validDuration(settings.dnsGroupWinTtl)
                if (winTtl.isNotEmpty()) directGroupServer["win_ttl"] = winTtl
            }
            val errorTtl = validDuration(settings.dnsGroupErrorTtl)
            if (errorTtl.isNotEmpty()) directGroupServer["error_ttl"] = errorTtl
            servers.add(directGroupServer)
            race.members[Tags.DNS_DIRECT] = listOf(Tags.DNS_DIRECT)
        }

        appFamilyGuard(state)?.let { headRules.add(it) }

        if (!state.forTest && settings.enableWarp) {
            val warpHosts = LinkedHashSet<String>()
            val ep = if (settings.warpMode == "masque") settings.warpMasqueEp else settings.warpEp
            val epHost = WarpHop.splitEndpoint(ep, 443).first.trim()
            if (epHost.isNotEmpty() && !epHost.contains(':') && epHost.any { it !in '0'..'9' && it != '.' }) {
                warpHosts.add(epHost)
            }
            if (settings.warpMode == "masque") {
                val sni = settings.warpMasqueSni.trim().ifEmpty { "consumer-masque.cloudflareclient.com" }
                if (!sni.contains(':') && sni.any { it !in '0'..'9' && it != '.' }) {
                    warpHosts.add(sni)
                }
            }
            if (warpHosts.isNotEmpty()) {
                headRules.add(
                    jsonObjectOf(
                        "domain" to JsonArray.of(*warpHosts.toTypedArray()),
                        "action" to "route",
                        "server" to Tags.DNS_DIRECT,
                    ),
                )
            }
        }


        if (!state.forTest && settings.dnsPredefinedEnable) {
            val predefined = PredefinedDns.parse(settings.dnsPredefinedRules) ?: emptyList()
            for (entry in predefined) {
                emitPredefinedFamily(headRules, entry.domain, entry.v4, "A")
                emitPredefinedFamily(headRules, entry.domain, entry.v6, "AAAA")
            }
        }

        if (!state.forTest && settings.dnsUseHosts) {
            servers.add(jsonObjectOf("tag" to Tags.DNS_HOSTS, "type" to "hosts"))
            // The transport NXDOMAINs whatever it cannot answer, hence the preferred_by gate and query_type limit.
            headRules.add(
                jsonObjectOf(
                    "preferred_by" to JsonArray.of(Tags.DNS_HOSTS),
                    "query_type" to JsonArray.of("A", "AAAA"),
                    "action" to "route",
                    "server" to Tags.DNS_HOSTS,
                    "disable_cache" to true,
                ),
            )
        }

        if (!state.forTest && settings.dnsMdnsEnable) {
            val mdnsObj = jsonObjectOf(
                "tag" to "dns-mdns",
                "type" to "mdns",
            )
            if (settings.dnsMdnsInterface.isNotEmpty()) mdnsObj["interface"] = settings.dnsMdnsInterface
            servers.add(mdnsObj)
            headRules.add(
                jsonObjectOf(
                    "domain_suffix" to JsonArray.of(".local"),
                    "action" to "route",
                    "server" to "dns-mdns",
                ),
            )
        }

        if (!state.forTest && state.echQueryNames.isNotEmpty()) {
            appendDnsRoute(
                headRules,
                jsonObjectOf("domain" to JsonValues.stringArray(state.echQueryNames), "query_type" to JsonArray.of("HTTPS")),
                Tags.DNS_DIRECT, false, race,
            )
        }

        if (!state.forTest && state.dnsTunnelDomains.isNotEmpty()) {
            appendDnsRoute(headRules, jsonObjectOf("domain_suffix" to JsonValues.stringArray(state.dnsTunnelDomains)), Tags.DNS_DIRECT, false, race)
        }

        if (!state.forTest && state.usesTorPlugin) {
            headRules.add(
                jsonObjectOf(
                    "domain_suffix" to JsonArray.of(".onion"),
                    "query_type" to JsonArray.of("A", "AAAA"),
                    "action" to "route",
                    "server" to Tags.DNS_FAKE,
                ),
            )
            // Keep HTTPS/SVCB and other non-A/AAAA queries for .onion off public remote DNS resolvers.
            headRules.add(
                jsonObjectOf(
                    "domain_suffix" to JsonArray.of(".onion"),
                    "action" to "predefined",
                ),
            )
        }

        if (!state.forTest && (settings.fakeIp || state.usesTorPlugin)) {
            val fakeServer = jsonObjectOf("tag" to Tags.DNS_FAKE, "type" to "fakeip", "inet4_range" to "198.18.0.0/15")
            // No inet6_range makes the transport answer AAAA empty itself; the rule stays on both types.
            // Not fc00::/18: the Tun's fc00::/7 private-range bypass would route fake addresses outside it.
            if (!settings.fakeIpDisableIpv6) fakeServer["inet6_range"] = "2001:db8::/32"
            servers.add(fakeServer)
            if (settings.fakeIp) {
                rules.add(jsonObjectOf("query_type" to JsonArray.of("A", "AAAA"), "action" to "route", "server" to Tags.DNS_FAKE))
            }
        }

        // Below the fakeip rule, which keeps answering A / AAAA for these sites as on the desktop (R6 §3.5).
        val pre = state.prerequisites
        // Keep the route profile order across unconditional and network-scoped rules.
        for ((server, conditions, selectors) in pre.dnsRoutes) {
            if (state.forTest && server == Tags.DNS_REMOTE) continue
            val disableIPv6 = when {
                state.forTest -> false
                server == Tags.DNS_DIRECT -> buildContext.directDnsDisableIpv6
                else -> settings.remoteDnsDisableIpv6
            }
            appendDnsRoutingRules(rules, selectors, server, disableIPv6, race, conditions)
        }
        // A test box builds no dns-remote server at all, so its fall-through goes out direct.
        val useDirectFinalDns = state.forTest || settings.dnsFinalOut == Tags.DIRECT ||
            (settings.dnsFinalOut == io.nekohasekai.sagernet.route.RouteDns.FINAL_AUTO && pre.dnsAutoDirect)
        appendDnsRoute(
            rules, JsonObject(),
            if (useDirectFinalDns) Tags.DNS_DIRECT else Tags.DNS_REMOTE,
            when {
                state.forTest -> false
                useDirectFinalDns -> buildContext.directDnsDisableIpv6
                else -> settings.remoteDnsDisableIpv6
            },
            race,
        )

        val dnsLocalObj = DnsServers.buildDnsObj(settings.underlyingDns.ifEmpty { "local" }, state.forTest)
        dnsLocalObj["tag"] = Tags.DNS_LOCAL
        servers.add(dnsLocalObj)

        // Each resolver's rule is prepended to the head rules in turn (:1150-1165), so the last one leads.
        val echRules = ArrayList<JsonObject>()
        var echDnsIdx = 0
        for ((name, resolver) in state.echResolvers) {
            val tag = hopTag(Tags.DNS_ECH_PREFIX, echDnsIdx++)
            val echDnsObj = DnsServers.buildDnsObj(resolver, state.forTest)
            echDnsObj["tag"] = tag
            echDnsObj["domain_resolver"] = Tags.DNS_LOCAL
            servers.add(echDnsObj)
            echRules.add(0, jsonObjectOf("domain" to JsonArray.of(name), "query_type" to JsonArray.of("HTTPS"), "action" to "route", "server" to tag))
        }

        val allRules = JsonArray()
        for (rule in echRules) allRules.add(rule)
        for (rule in headRules) allRules.add(rule)
        for (rule in rules) allRules.add(rule)
        val dns = jsonObjectOf("servers" to servers, "rules" to allRules, "cache_capacity" to settings.dnsCacheCapacity)
        if (!state.forTest && settings.vpnMode && settings.ipv6Enabled) {
            dns["adaptive_direct_servers"] = JsonArray.of(*directTags.toTypedArray())
        }
        if (settings.dnsDisableCache) dns["disable_cache"] = true
        if (settings.dnsDisableExpire) dns["disable_expire"] = true
        if (settings.dnsReverseMapping) dns["reverse_mapping"] = true
        val queryTimeout = validDuration(settings.dnsQueryTimeout)
        if (queryTimeout.isNotEmpty()) dns["timeout"] = queryTimeout
        // The core refuses the config outright when optimistic meets either cache switch.
        if (settings.dnsOptimistic && !settings.dnsDisableCache && !settings.dnsDisableExpire) {
            val optimisticTimeout = validDuration(settings.dnsOptimisticTimeout)
            dns["optimistic"] = if (optimisticTimeout.isEmpty()) true
            else jsonObjectOf("enabled" to true, "timeout" to optimisticTimeout)
        }
        state.coreConfig["dns"] = dns
        if (!state.forTest) addByeDpiResolver(state)
    }

    private fun addByeDpiResolver(state: BuildState) {
        val targets = state.outbounds.filterIsInstance<JsonObject>().filter {
            it.string("type") == "byedpi" && !it.contains("detour") &&
                (!it.contains("domain_resolver") || it.obj("domain_resolver").string("server") == Tags.DNS_DIRECT)
        }
        if (targets.isEmpty() || DnsServers.splitDnsAddresses(settings.directDns).size != 1) return
        val servers = state.coreConfig.obj("dns").array("servers")
        val direct = servers.filterIsInstance<JsonObject>().firstOrNull { it.string("tag") == Tags.DNS_DIRECT } ?: return
        val ip = direct.string("server")
        if (direct.string("type") != "udp" || direct.int("server_port") !in listOf(0, 53) || !Hosts.isIpAddress(ip)) return
        // Only race the configured resolver against its own known HTTPS endpoint.
        val backup = DnsServers.buildDnsObj(DnsServers.upgradeUdpDnsToDoH(ip))
        if (backup.string("type") != "https" || backup.string("server") != ip) return
        backup["tag"] = "dns-byedpi-https"
        servers.add(backup)
        servers.add(jsonObjectOf(
            "type" to "group", "tag" to "dns-byedpi", "mode" to "parallel",
            "servers" to JsonArray.of(Tags.DNS_DIRECT, "dns-byedpi-https"),
        ))
        targets.forEach { outbound ->
            val resolver = if (outbound.contains("domain_resolver")) outbound.obj("domain_resolver")
                else directDomainResolver(buildContext)
            resolver["server"] = "dns-byedpi"
            outbound["domain_resolver"] = resolver
        }
    }

    /**
     * #90, Android-only: without FakeIP apps resolve names themselves, so the route's `resolve` action only ever sees
     * IP literals and an "only" resolve strategy did nothing. This answers the other family empty for the queries
     * apps send instead. It is no rule `strategy`: that needs the legacy DNS mode, which the query_type rules here
     * rule out (dns/router.go resolveLegacyDNSMode). Proxy-server and direct-domain lookups name their server
     * (domain_resolver) and never walk the rules, so only the app-facing inbounds are affected. ipv6_only is left out
     * while the tun has no IPv6 address: Android then keeps VPN apps off IPv6, and A-less answers would cut them off.
     */
    private fun appFamilyGuard(state: BuildState): JsonObject? {
        if (state.forTest || settings.fakeIp) return null
        val dropped = when (settings.resolveDomainStrategy) {
            "ipv4_only" -> "AAAA"
            "ipv6_only" -> if (settings.vpnMode && !settings.ipv6Enabled) return null else "A"
            else -> return null
        }
        return jsonObjectOf(
            "inbound" to appFacingInbounds(includeDnsIn = true),
            "query_type" to JsonArray.of(dropped),
            "action" to "predefined",
        )
    }

    private fun appFacingInbounds(includeDnsIn: Boolean = false): JsonArray {
        val list = JsonArray()
        if (includeDnsIn) list.add(Tags.DNS_IN)
        list.add(Tags.MIXED_IN)
        list.add(captureInbound)
        if (settings.shareSocksInboundEnabled) list.add(Tags.SHARE_SOCKS_IN)
        if (settings.tproxyInboundEnabled && settings.tproxyInboundPort in 1..65535) list.add(Tags.TPROXY_IN)
        if (settings.redirectInboundEnabled && settings.redirectInboundPort in 1..65535) list.add(Tags.REDIRECT_IN)
        return list
    }

    // The desktop never stores a malformed duration (dialog_manage_routes.cpp:230-237) and the core rejects one.
    private fun validDuration(text: String): String = text.trim().takeIf { it.isNotEmpty() && isValidDuration(it) } ?: ""

    /**
     * appendDnsRoutingRules (:386-399): one rule-set rule and one inline rule that always carries all four keys, both
     * narrowed by the route rule's network [conditions] if it has any.
     */
    private fun appendDnsRoutingRules(
        rules: JsonArray, selectors: DomainSelectors, server: String, disableIPv6: Boolean, race: DnsRace,
        conditions: JsonObject = JsonObject(),
    ) {
        // A DNS rule pins the DNS mode a set's metadata implies at start (dns/router.go:229-276): the download of a
        // set that started empty could flip it and be refused before it is cached (rule_set_remote.go:214), so
        // every later start would fail on it again.
        if (selectors.ruleSets.isNotEmpty() && !settings.deferRuleSets) {
            appendDnsRoute(rules, conditions.copy().merge(jsonObjectOf("rule_set" to selectors.ruleSets)), server, disableIPv6, race)
        }
        if (selectors.hasInlineConditions()) {
            appendDnsRoute(
                rules,
                conditions.copy().merge(
                    jsonObjectOf(
                        "domain" to selectors.domains,
                        "domain_suffix" to selectors.suffixes,
                        "domain_keyword" to selectors.keywords,
                        "domain_regex" to selectors.regexes,
                    )
                ),
                server, disableIPv6, race,
            )
        }
    }

    /** A DNS rule, or a logical one's sub-rule, that matches a rule-set. */
    private fun referencesRuleSet(rule: Any): Boolean =
        rule is JsonObject && (rule.contains("rule_set") || rule.array("rules").any(::referencesRuleSet))

    // "*." is rewritten to the queried name by the core; a family without an address is refused rather than passed
    // through, else the other family defeats the override (:936-957).
    private fun emitPredefinedFamily(rules: JsonArray, domain: String, addresses: List<String>, type: String) {
        if (addresses.isEmpty()) {
            rules.add(jsonObjectOf("domain" to domain, "action" to "predefined", "query_type" to type, "rcode" to "NXDOMAIN"))
            return
        }
        val answers = JsonArray()
        for (address in addresses) answers.add("*. IN $type $address")
        rules.add(jsonObjectOf("domain" to domain, "action" to "predefined", "query_type" to type, "rcode" to "NOERROR", "answer" to answers))
    }

    /**
     * appendDnsRoute (generate.cpp): the AAAA guard answers empty instead of falling through to another server. A role
     * with several servers ([DnsRace]) races them: one `evaluate` per member, then a `respond` per member and
     * definitive rcode, then a SERVFAIL on the same conditions.
     */
    private fun appendDnsRoute(rules: JsonArray, conditions: JsonObject, server: String, disableIPv6: Boolean, race: DnsRace) {
        if (disableIPv6) {
            val guard = conditions.copy()
            guard["query_type"] = JsonArray.of("AAAA")
            guard["action"] = "predefined"
            rules.add(guard)
        }
        val members = race.members[server].orEmpty()
        if (members.size < 2) {
            val route = conditions.copy()
            route["action"] = "route"
            route["server"] = server
            rules.add(route)
            return
        }
        // Evaluates precede the race rules: an armed race rule would hold back each later non-speculative evaluate.
        val prefix = "race${race.groups++}-"
        for ((i, member) in members.withIndex()) {
            val evaluate = conditions.copy()
            evaluate["action"] = "evaluate"
            evaluate["server"] = member
            evaluate["tag"] = "$prefix$i"
            rules.add(evaluate)
        }
        for (rcode in listOf("NOERROR", "NXDOMAIN")) {
            for (i in members.indices) {
                rules.add(jsonObjectOf("match_response" to "$prefix$i", "response_rcode" to rcode, "action" to "respond", "race" to true))
            }
        }
        // Held until every race rule missed; without it the query would fall through to a later rule's server.
        val fail = conditions.copy()
        fail["action"] = "predefined"
        fail["rcode"] = "SERVFAIL"
        rules.add(fail)
    }

    /** buildRouteSection (:1957-2146) for a structured route profile. */
    private fun buildRouteSection(state: BuildState, route: RouteProfile) {
        val sourceIndexes = ArrayList<Int>()
        val profileRules = getRouteRules(state, route, sourceIndexes)
        if (state.failed) return
        if (!state.forTest) {
            try {
                state.adblockRoutingPolicy = io.nekohasekai.sagernet.route.RoutingAdblockPolicy.compile(route, settings.adblockRoutingOnly, sourceIndexes)
            } catch (e: IllegalArgumentException) {
                state.error = e.message.orEmpty()
                return
            }
        }
        val mismatch = state.bridgeIngressMismatch()
        if (mismatch.isNotEmpty()) {
            state.error = mismatch
            return
        }
        val rules = JsonArray()
        val origins = state.routeRuleOrigins
        fun append(rule: JsonObject, kind: RouteRuleOriginKind) {
            rules.add(rule)
            origins.add(RouteRuleOrigin(kind))
        }
        // Bridge rules come first: what Xray hands back must reach its tailing hop before any other rule sees it.
        for (i in state.xrayToSingBridges.indices) {
            append(
                jsonObjectOf("inbound" to bridgeTagFor(state.singIngressTags, i), "action" to "route", "outbound" to state.singIngressTags[i]),
                RouteRuleOriginKind.XRAY_BRIDGE,
            )
        }
        val dnsHijackRule = jsonObjectOf("protocol" to "dns", "action" to "hijack-dns")
        // Address-dependent routes cannot be replayed safely after an address-family change.
        val familyIndependentRuleKeys = setOf(
            "action", "outbound", "domain", "domain_suffix", "domain_keyword", "domain_regex",
            "process_name", "process_path", "process_path_regex", "package_name", "network", "port", "port_range",
        )
        val adSets = linkedMapOf<String, AdSrs.Source>()
        if (!state.forTest) for (raw in settings.adblockSrs) {
            val source = AdSrs.resolve(raw, settings.prefetchedRuleSetPaths)
            if (source == null) {
                state.error = if (raw.startsWith(AdSrs.LOCAL)) "Missing AdBlock SRS: " + raw.removePrefix(AdSrs.LOCAL)
                    else "Invalid AdBlock SRS URL"
                return
            }
            val existing = state.prerequisites.ruleSets[source.tag]
            val previous = adSets[source.tag]
            if ((previous != null && previous != source) ||
                (existing != null && (source.path != null || (source.tag != AdSrs.ALL && existing != source.url)))) {
                state.error = "Conflicting AdBlock SRS tag: " + source.tag
                return
            }
            adSets[source.tag] = source
        }
        val fallbackSafeRules = adSets.isEmpty() && profileRules.all { rule ->
            rule == dnsHijackRule || (rule is JsonObject &&
                rule.string("action") in setOf("route", "reject") &&
                rule.keys().all { it in familyIndependentRuleKeys })
        }
        val adaptiveDirectTags = state.coreConfig.obj("dns").array("adaptive_direct_servers")
        if (!state.forTest && fallbackSafeRules && adaptiveDirectTags.isNotEmpty() &&
            !settings.fakeIp && !state.usesTorPlugin && settings.resolveDomainStrategy.isEmpty() &&
            buildContext.directDomainStrategy().isEmpty() && !buildContext.useDnsObject &&
            settings.lxCustomJson.isBlank()) {
            state.outbounds.filterIsInstance<JsonObject>()
                .firstOrNull { it.string("type") == "direct" && it.string("tag") == Tags.DIRECT }
                ?.set("adaptive_ipv4_fallback_servers", adaptiveDirectTags.copy())
        }
        val sniff = jsonObjectOf("action" to "sniff")
        // Ignore the duplicate built-in DNS rule; other profile rules may change the outbound.
        if (!state.forTest && settings.lxFastFail && settings.vpnMode && settings.ipv6Enabled &&
            adSets.isEmpty() && profileRules.all { it == dnsHijackRule } && settings.resolveDomainStrategy.isEmpty() && !state.usesTorPlugin &&
            (settings.lxCustomJson.isBlank() || !JsonInput.parseObject(settings.lxCustomJson).contains("fast_fail"))) {
            sniff["tcp_lookahead"] = jsonObjectOf("ip_version" to JsonArray.of(6))
        }
        append(sniff, RouteRuleOriginKind.SNIFF)
        if (settings.resolveDomainStrategy.isNotEmpty()) {
            append(
                jsonObjectOf("inbound" to appFacingInbounds(), "action" to "resolve", "strategy" to settings.resolveDomainStrategy),
                RouteRuleOriginKind.RESOLVE,
            )
        }
        append(dnsHijackRule, RouteRuleOriginKind.DNS_HIJACK)
        if (!state.forTest) {
            append(jsonObjectOf("inbound" to Tags.DNS_IN, "action" to "reject"), RouteRuleOriginKind.DNS_INBOUND_REJECT)
            excludedAppsRule()?.let { append(it, RouteRuleOriginKind.EXCLUDED_APPS) }
            if (adSets.isNotEmpty()) {
                val tags = JsonArray().apply { adSets.keys.forEach { add(it) } }
                val match = jsonObjectOf("inbound" to appFacingInbounds(), "rule_set" to tags)
                val exempt = settings.adblockSrsExempt.filter { it.isNotBlank() }.distinct()
                val reject = if (exempt.isEmpty()) match else {
                    val packages = JsonArray().apply { exempt.forEach { add(it) } }
                    val allowed = jsonObjectOf("package_name" to packages, "invert" to true)
                    jsonObjectOf("type" to "logical", "mode" to "and", "rules" to JsonArray.of(match, allowed))
                }
                reject["action"] = "reject"
                append(reject, RouteRuleOriginKind.AD_BLOCK)
            }
        }
        if (!state.forTest && state.usesTorPlugin) {
            append(
                jsonObjectOf("domain_suffix" to JsonArray.of(".onion"), "action" to "route", "outbound" to Tags.PROXY),
                RouteRuleOriginKind.TOR_ONION,
            )
        }
        // The build copy lacks the disabled rules; an origin names a rule by its place in the stored profile.
        val storedIndexes = routing.profile?.rules?.withIndex()?.filter { !it.value.disabled }?.map { it.index }.orEmpty()
        for ((i, rule) in profileRules.withIndex()) {
            if (rule == dnsHijackRule) continue

            val target = (rule as? JsonObject)?.string("outbound").orEmpty()
            val tcpOnly = target in state.tcpOnlyRouteTags ||
                (!state.proxySupportsUdp &&
                    (target == Tags.PROXY || target == Tags.WARP_BYPASS))
            val forceBlockQuic = settings.blockQuic &&
                (target == Tags.PROXY || target == Tags.WARP_BYPASS)

            if (!state.forTest && rule is JsonObject && rule.string("action") == "route" && (tcpOnly || forceBlockQuic)) {
                val match = rule.copy()
                for (key in listOf(
                    "action", "outbound", "method", "no_drop",
                    "override_address", "override_port",
                    "tls_fragment", "tls_fragment_fallback_delay",
                    "tls_record_fragment", "tls_spoof",
                    "tls_spoof_method", "override_destination", "strategy",
                )) {
                    match.remove(key)
                }

                val quic = if (forceBlockQuic) {
                    jsonObjectOf("network" to "udp", "port" to 443)
                } else {
                    jsonObjectOf("protocol" to "quic")
                }
                val reject = if (match.isEmpty()) {
                    quic
                } else {
                    jsonObjectOf(
                        "type" to "logical",
                        "mode" to "and",
                        "rules" to JsonArray.of(match, quic),
                    )
                }
                reject["action"] = "reject"
                append(reject, RouteRuleOriginKind.QUIC_REJECT)
            }

            rules.add(rule)
            val source = sourceIndexes[i]
            origins.add(
                if (source < 0) RouteRuleOrigin(RouteRuleOriginKind.AD_BLOCK)
                else RouteRuleOrigin(RouteRuleOriginKind.PROFILE_RULE, storedIndexes.getOrElse(source) { source }, route.rules[source].name)
            )
        }
        val defaultOutbound = route.default_outbound_id
        // Reject QUIC when Block QUIC (UDP 443) is enabled, or on TCP-only default proxies.
        if (!state.forTest) {
            if (settings.blockQuic) {
                append(jsonObjectOf("network" to "udp", "port" to 443, "action" to "reject"), RouteRuleOriginKind.QUIC_REJECT)
            } else if (!state.proxySupportsUdp &&
                (defaultOutbound == OutboundIds.PROXY || defaultOutbound == OutboundIds.WARP_BYPASS)
            ) {
                append(jsonObjectOf("protocol" to "quic", "action" to "reject"), RouteRuleOriginKind.QUIC_REJECT)
            }
        }
        // A block default is a direct final that nothing reaches (:2064-2068, :2126-2128).
        if (defaultOutbound == OutboundIds.BLOCK) append(jsonObjectOf("action" to "reject"), RouteRuleOriginKind.BLOCK_FINAL)

        val routeObj = JsonObject()
        routeObj["rules"] = rules
        val ruleSets = buildRuleSetArray(state)
        for ((tag, source) in adSets) {
            if (tag in state.prerequisites.ruleSets) continue
            if (source.path != null) {
                ruleSets.add(jsonObjectOf("type" to "local", "format" to "binary", "tag" to tag, "path" to source.path))
            } else {
                val url = requireNotNull(source.url)
                ruleSets.add(remoteRuleSet(tag, if (tag == AdSrs.ALL) RuleSets.mirrorLink(url, settings.rulesetMirror) else url))
            }
        }
        routeObj["rule_set"] = ruleSets
        routeObj["final"] = when (defaultOutbound) {
            OutboundIds.BLOCK -> Tags.DIRECT
            OutboundIds.WARP_BYPASS -> if (settings.enableWarp) Tags.WARP_BYPASS else Tags.PROXY
            else -> OutboundIds.toName(defaultOutbound)
        }
        if (ruleSets.any { it is JsonObject && it.string("type") == "remote" && !it.contains("http_client") }) {
            val client = jsonObjectOf("tag" to "http-default")
            val finalTag = routeObj.string("final")
            if (finalTag != Tags.DIRECT) client["detour"] = finalTag
            else if (proxyReachesInternet(state)) client["detour"] = Tags.PROXY
            state.coreConfig["http_clients"] = JsonArray.of(client)
            routeObj["default_http_client"] = "http-default"
        }
        // Keep app identity available when AdBlock is enabled during an active VPN session.
        if (settings.trafficStats || (!state.forTest && (settings.vpnMode || settings.adblockEnable || adSets.isNotEmpty() || state.adblockRoutingPolicy.isNotEmpty()))) {
            routeObj["find_process"] = true
        }
        routeObj["default_domain_resolver"] = directDomainResolver(buildContext)
        if (settings.vpnMode) routeObj["auto_detect_interface"] = true
        state.coreConfig["route"] = routeObj
    }

    /** False for a direct outbound (core refuses detour to empty direct) or VPN-gate-only tunnels. */
    private fun proxyReachesInternet(state: BuildState): Boolean {
        val proxy = (state.outbounds.asSequence() + state.endpoints.asSequence())
            .firstOrNull { it is JsonObject && it.string("tag") == Tags.PROXY } as JsonObject? ?: return false
        return proxy.string("type") != "direct"
    }

    /**
     * get_route_rules(false, outboundMap) (RouteProfile.cpp:593-628) with get_rule_json (RouteRule.cpp:82-190): simple
     * rules without a condition are skipped and the adblock reject goes in front of the first `route` rule, else last.
     * Endpoint rules are skipped (no auxiliary endpoints on Android), rule-level TLS spoof is dropped (D8), so is a
     * TLS fragment fallback delay the core would refuse (an imported value; the editor checks its own), so is
     * tls_record_fragment next to tls_fragment on route-options, and a rule
     * whose apps include unidentified ones, or that has both apps and package regexes, becomes a logical rule
     * ([RouteRule.toConfigJson]).
     */
    private fun getRouteRules(state: BuildState, route: RouteProfile, sourceIndexes: MutableList<Int>? = null): JsonArray {
        val out = JsonArray()
        for ((index, rule) in route.rules.withIndex()) {
            val type = RuleType.ofId(rule.type)
            if (type == RuleType.ENDPOINT_PREFERRED_BY) continue
            if (rule.isEmpty()) continue
            val json = rule.toConfigJson(state.prerequisites.outboundMap[rule.outbound_id])
            if (json.isEmpty()) {
                state.error = "Aborted generating routing section, an error has occurred"
                return out
            }
            var stripped = json.contains("tls_spoof")
            json.remove("tls_spoof")
            json.remove("tls_spoof_method")
            if (json.contains("tls_fragment_fallback_delay") && validDuration(json.string("tls_fragment_fallback_delay")).isEmpty()) {
                json.remove("tls_fragment_fallback_delay")
                stripped = true
            }
            // Mutually exclusive for route-options only (rule_action.go; a route action embeds the raw options unchecked);
            // an imported rule can carry both, the editor cannot.
            if (json.string("action") == "route-options" && json.contains("tls_fragment") && json.contains("tls_record_fragment")) {
                json.remove("tls_record_fragment")
            }
            // The core refuses a route-options rule left without options ("empty route option action").
            if (stripped && json.string("action") == "route-options" && ROUTE_OPTION_KEYS.none { json.contains(it) }) continue
            out.add(json)
            sourceIndexes?.add(index)
        }
        return out
    }

    /**
     * Optional advertising sets are merged with the profile sets by tag in buildRouteSection.
     */
    private fun buildRuleSetArray(state: BuildState): JsonArray {
        val out = JsonArray()
        val sets = state.prerequisites.ruleSets
        for ((tag, url) in sets) out.add(remoteRuleSet(tag, url))
        return out
    }

    private fun remoteRuleSet(tag: String, url: String): JsonObject {
        val ruleSet = jsonObjectOf("type" to "remote", "tag" to tag, "format" to "binary", "url" to url)
        if (settings.rulesetUpdateInterval.isNotBlank()) {
            ruleSet["update_interval"] = settings.rulesetUpdateInterval
        }
        val prefetched = settings.prefetchedRuleSetPaths[tag]
        if (prefetched != null) {
            ruleSet["initial_path"] = prefetched
        } else if (settings.deferRuleSets) {
            // StartContext reads initial_path only without a cached copy, instead of failing the start on a fetch
            // (rule_set_remote.go:97-140); the updater then fetches such a set right away (rule_set_updater.go:45-50).
            ruleSet["initial_path"] = EMPTY_RULE_SET_PATH
        }
        if (settings.deferRuleSets) {
            ruleSet["http_client"] = jsonObjectOf("detour" to Tags.PROXY)
        }
        return ruleSet
    }

    /** buildExperimentalSection (:2133-2155). */
    private fun buildExperimentalSection(state: BuildState) {
        if (state.forTest) return
        val experimental = JsonObject()
        // V4WarLiteCore is built without -tags with_clash_api; experimental.clash_api is unsupported and fails start.
        // API/dashboard traffic is served via services[{type:"api"}] in buildServicesSection.
        // enabled is unconditional: the same file backs the remote rule-set cache and the auto-selector's last pick.
        // FakeIP mappings are always kept: apps still dial the previous run's fake addresses (TTL 600 s) after a
        // restart, which Android does on every reload, and a fresh store does not know them.
        experimental["cache_file"] = jsonObjectOf(
            "enabled" to true,
            "store_fakeip" to (settings.dnsPersistCache || settings.fakeIp || state.usesTorPlugin),
            "store_dns" to settings.dnsPersistCache,
        )
        state.coreConfig["experimental"] = experimental
    }

    private fun calculateSafeMemoryLimitMb(): Long {
        return try {
            val am = io.nekohasekai.sagernet.SagerNet.application.getSystemService(android.content.Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
            val memInfo = android.app.ActivityManager.MemoryInfo()
            if (am != null) {
                am.getMemoryInfo(memInfo)
                val totalMemMb = if (memInfo.totalMem > 0) memInfo.totalMem / (1024 * 1024) else 0L
                val memoryClassMb = am.memoryClass.toLong()
                val calculated = if (totalMemMb > 0) (totalMemMb / 4) else (memoryClassMb * 3 / 2)
                calculated.coerceIn(256L, 1024L)
            } else {
                384L
            }
        } catch (_: Throwable) {
            384L
        }
    }

    /**
     * buildServicesSection (:2186-2212): the core builds the traffic tracker from the mere presence of an api service;
     * with a port it also serves the sing-box dashboard, the copy the app bundles and unpacks into [DASHBOARD_PATH]
     * before the start, like the desktop.
     */
    private fun buildServicesSection(state: BuildState) {
        if (state.forTest) return
        val services = JsonArray()

        // sing-box oom_killer service (runtime limit dynamically calculated from device RAM)
        val oomLimitMb = calculateSafeMemoryLimitMb()
        val oomService = jsonObjectOf(
            "type" to "oom-killer",
            "memory_limit" to "${oomLimitMb}MB",
        )
        services.add(oomService)

        val dashboard = settings.apiPort > 0
        val effectivePort = if (dashboard) settings.apiPort else if (settings.clashApiEnabled) settings.clashApiPort else 0
        val effectiveSecret = if (dashboard) settings.apiSecret else settings.clashApiSecret
        if (effectivePort > 0 || settings.trafficStats) {
            val api = jsonObjectOf(
                "type" to "api",
                "listen" to "127.0.0.1",
                "listen_port" to effectivePort,
                "secret" to effectiveSecret,
            )
            if (dashboard) {
                // Defaults to "*", i.e. any page the user visits could reach loopback.
                api["access_control_allow_origin"] = JsonArray.of("http://127.0.0.1:${settings.apiPort}")
                api["dashboard"] = jsonObjectOf("enabled" to true, "path" to DASHBOARD_PATH)
            }
            services.add(api)
        }
        state.coreConfig["services"] = services
    }

    /** buildXrayConfig (:2189-2221): one socks inbound and routing rule per Xray ingress, no dns object. */
    private fun buildXrayConfig(state: BuildState) {
        if (state.xrayOutbounds.isEmpty()) return
        state.isXrayNeeded = true
        if (state.xrayIngressTags.size != state.singToXrayBridges.size) {
            state.error = "xray ingress tags size does not match bridge count!"
            return
        }
        val inbounds = JsonArray()
        val routeRules = JsonArray()
        for (i in state.xrayIngressTags.indices) {
            val outboundTag = state.xrayIngressTags[i]
            val inboundTag = "$outboundTag-inbound"
            inbounds.add(xraySocksInbound(inboundTag, state.singToXrayBridges[i]))
            routeRules.add(jsonObjectOf("type" to "field", "inboundTag" to JsonArray.of(inboundTag), "outboundTag" to outboundTag))
        }
        state.xrayConfig["log"] = jsonObjectOf(
            "loglevel" to settings.xrayLogLevel,
            "access" to if (settings.xrayLogLevel == "info") "" else "none",
        )
        state.xrayConfig["inbounds"] = inbounds
        state.xrayConfig["outbounds"] = state.xrayOutbounds
        state.xrayConfig["routing"] = jsonObjectOf("domainStrategy" to "AsIs", "rules" to routeRules)
    }

    /** The first IPv4 tun address of a custom full config (:2316-2331). */
    private fun tunIPv4CidrOf(core: JsonObject): String? {
        for (item in core.array("inbounds")) {
            val inbound = item as? JsonObject ?: continue
            if (inbound.string("type") != "tun") continue
            val addresses = if (inbound.isString("address")) listOf(inbound.string("address")) else inbound.array("address").strings()
            val cidr = addresses.firstOrNull { it.isNotEmpty() && !it.contains(':') }
            if (cidr != null) return cidr
        }
        return null
    }

    companion object {
        internal const val DEFAULT_REMOTE_DNS_BOOTSTRAP = "https://1.1.1.1/dns-query"

        /**
         * Returns a guaranteed IP-based DNS bootstrap address so resolving a domain-based remote DNS server
         * can never loop back through domain resolution or leak to the ISP's local resolver.
         */
        internal fun resolveIpBootstrapAddress(configured: String): String {
            val trimmed = configured.trim()
            if (trimmed.isNotEmpty()) {
                val parsed = DnsServers.parseDnsAddress(trimmed).address
                if (parsed != null && parsed.type != "local" && parsed.type != "mdns" &&
                    parsed.server.isNotEmpty() && Hosts.isIpAddress(parsed.server)
                ) {
                    return trimmed
                }
            }
            return DEFAULT_REMOTE_DNS_BOOTSTRAP
        }

        /**
         * apiDashboardDir (generate.h:10-11), the api service's `dashboard.path` relative to the core's working dir;
         * not the Clash external_ui dir, which holds a different UI.
         */
        const val DASHBOARD_PATH = "sb-dashboard"

        /** The empty binary rule-set a deferred start begins uncached sets with, relative to the core's working dir. */
        const val EMPTY_RULE_SET_PATH = "empty-rule-set.srs"

        /** Root mode's hidden tun takes the default network's MTU: a connected socket's IP_MTU reports the route's. */
        private const val ROOT_HIDDEN_TUN_MTU = 1500

        /** The core's transparent listener of Root mode without an interface (Throne core/mobile). */
        const val ROOT_TPROXY_TYPE = "root_tproxy"

        private val SELECTOR_PREFIXES = listOf("ruleset:", "domain:", "suffix:", "keyword:", "regex:", "ip:")

        /**
         * The JSON fields of the fork's RawRouteOptionsActionOptions (option/rule_action.go). network_type is a match
         * condition there, not an option, so it never keeps a route-options rule from being empty.
         */
        private val ROUTE_OPTION_KEYS = listOf(
            "override_address", "override_port", "network_strategy", "fallback_delay", "udp_disable_domain_unmapping",
            "udp_connect", "udp_timeout", "tls_fragment", "tls_fragment_fallback_delay", "tls_record_fragment", "tls_spoof",
            "tls_spoof_method",
        )

        /** IsValidDuration (generate.cpp): the sing-box duration grammar ([Validation.duration]), not negative, e.g. `1m30s`. */
        @JvmStatic
        fun isValidDuration(text: String): Boolean = Validation.duration(text, Validation.DurationRule(Empty.Required)).isEmpty()
    }
}

/** ChainBuildMark (generate.cpp): what buildOutboundChain leaves behind, so a test batch can drop a profile whose chain failed halfway. */
private class ChainBuildMark(private val state: BuildState) {
    private val outbounds = state.outbounds.size
    private val endpoints = state.endpoints.size
    private val xrayOutbounds = state.xrayOutbounds.size
    private val xrayIngressTags = state.xrayIngressTags.size
    private val singIngressTags = state.singIngressTags.size
    private val singToXrayBridges = state.singToXrayBridges.size
    private val xrayToSingBridges = state.xrayToSingBridges.size
    private val echQueryNames = state.echQueryNames.size
    private val dnsTunnelDomains = state.dnsTunnelDomains.size
    private val echResolvers = HashSet(state.echResolvers.keys)
    private val xrayConfig = state.xrayConfig
    private val isXrayNeeded = state.isXrayNeeded
    private val lastXrayFullBridge = state.lastXrayFullBridge

    private fun <T> truncate(list: MutableList<T>, size: Int) {
        while (list.size > size) list.removeAt(list.size - 1)
    }

    fun rollback() {
        state.outbounds.truncate(outbounds)
        state.endpoints.truncate(endpoints)
        state.xrayOutbounds.truncate(xrayOutbounds)
        truncate(state.xrayIngressTags, xrayIngressTags)
        truncate(state.singIngressTags, singIngressTags)
        truncate(state.singToXrayBridges, singToXrayBridges)
        truncate(state.xrayToSingBridges, xrayToSingBridges)
        truncate(state.echQueryNames, echQueryNames)
        truncate(state.dnsTunnelDomains, dnsTunnelDomains)
        state.echResolvers.keys.retainAll(echResolvers)
        state.xrayConfig = xrayConfig
        state.isXrayNeeded = isXrayNeeded
        state.lastXrayFullBridge = lastXrayFullBridge
        state.error = ""
    }
}

/** What Root mode without an interface captures ([GeneratedConfig.rootTproxy]). */
class RootTproxyCapture(
    @JvmField val includePackages: List<String>,
    @JvmField val excludePackages: List<String>,
    /** The destinations left out of the capture, both families. */
    @JvmField val bypass: List<String>,
    @JvmField val ipv6: Boolean,
)

/** Records every profile id a build reads (buildProfileSink, generate.cpp:411-418). */
private class RecordingProfiles(private val inner: ProfileProvider) : ProfileProvider {
    val ids = LinkedHashSet<Long>()

    override fun get(id: Long): Outbound? = inner.get(id)?.also { ids.add(id) }

    override fun groupOf(id: Long): ProfileGroup? = inner.groupOf(id)
}

/** kChainStepSyntheticIdBase (generate.cpp): far below every sentinel id (-1, WarpHop.PROFILE_ID). */
private const val CHAIN_STEP_SYNTHETIC_ID_BASE = -2_000_000L

/**
 * TestBuildOptions (generate.cpp): [chainPrefix] numbers the candidates `<prefix>-<n>` from 1 instead of
 * `proxy-<profile id>`; without [validate] a candidate is not checked first and a failed build fails the whole box.
 */
private class TestBuildOptions(val chainPrefix: String? = null, val validate: Boolean = true) {
    companion object {
        val DEFAULT = TestBuildOptions()
    }
}
