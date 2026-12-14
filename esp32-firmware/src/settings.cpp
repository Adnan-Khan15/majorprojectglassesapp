#include "settings.h"
#include <Preferences.h>

namespace settings {
static Settings s;
static Preferences prefs;

void load() {
    prefs.begin("glasses", true);
    s.volume = prefs.getUChar("vol", s.volume);
    s.ceilingPct = prefs.getUChar("ceil", s.ceilingPct);
    s.holdMs = prefs.getUShort("hold", s.holdMs);
    s.tofSamples = prefs.getUChar("tofn", s.tofSamples);
    s.tofBudgetMs = prefs.getUShort("tofb", s.tofBudgetMs);
    s.micGainX10 = prefs.getUChar("micg", s.micGainX10);
    s.tapGapMs = prefs.getUShort("tgap", s.tapGapMs);
    Settings d;  // defaults, for anything invalid below
    s.proxSlowMm = prefs.getUShort("pxs", s.proxSlowMm);
    s.proxMediumMm = prefs.getUShort("pxm", s.proxMediumMm);
    s.proxFastMm = prefs.getUShort("pxf", s.proxFastMm);
    s.proxCriticalMm = prefs.getUShort("pxc", s.proxCriticalMm);
    s.proxHystMm = prefs.getUShort("pxh", s.proxHystMm);
    s.proxDebounceN = prefs.getUChar("pxn", s.proxDebounceN);
    s.proxCooldownS = prefs.getUChar("pxcd", s.proxCooldownS);
    s.proxApproachMmS = prefs.getUShort("pxa", s.proxApproachMmS);
    s.proxDecisionS = prefs.getUChar("pxd", s.proxDecisionS);
    s.proxBudgetMs = prefs.getUChar("pxb", s.proxBudgetMs);
    prefs.end();
    // Clamp anything out of range (corrupt NVS, older firmware).
    if (s.volume > 100) s.volume = 100;
    if (s.ceilingPct > 100 || s.ceilingPct == 0) s.ceilingPct = 50;
    if (s.holdMs < 200 || s.holdMs > 2000) s.holdMs = 500;
    if (s.tofSamples < 1 || s.tofSamples > 15) s.tofSamples = 5;
    if (s.tofBudgetMs < 20 || s.tofBudgetMs > 500) s.tofBudgetMs = 200;
    if (s.micGainX10 < 1 || s.micGainX10 > 160) s.micGainX10 = 10;
    if (s.tapGapMs < 200 || s.tapGapMs > 800) s.tapGapMs = d.tapGapMs;
    if (s.proxBudgetMs < 20 || s.proxBudgetMs > 100) s.proxBudgetMs = d.proxBudgetMs;
    prox_config_t c;
    toProxConfig(s, &c);
    if (!prox_config_valid(&c)) {  // all proximity values back to defaults together
        uint8_t budget = s.proxBudgetMs;
        s.proxSlowMm = d.proxSlowMm; s.proxMediumMm = d.proxMediumMm; s.proxFastMm = d.proxFastMm;
        s.proxCriticalMm = d.proxCriticalMm; s.proxHystMm = d.proxHystMm; s.proxDebounceN = d.proxDebounceN;
        s.proxCooldownS = d.proxCooldownS; s.proxApproachMmS = d.proxApproachMmS; s.proxDecisionS = d.proxDecisionS;
        s.proxBudgetMs = budget;
    }
}

void toProxConfig(const Settings& st, prox_config_t* c) {
    prox_default_config(c);
    c->slow_mm = st.proxSlowMm;
    c->medium_mm = st.proxMediumMm;
    c->fast_mm = st.proxFastMm;
    c->critical_mm = st.proxCriticalMm;
    c->hyst_mm = st.proxHystMm;
    c->debounce_n = st.proxDebounceN;
    c->cooldown_ms = (uint16_t)(st.proxCooldownS * 1000u);
    c->approach_mm_s = st.proxApproachMmS;
    c->decision_ms = (uint16_t)(st.proxDecisionS * 1000u);
}

void save() {
    prefs.begin("glasses", false);
    prefs.putUChar("vol", s.volume);
    prefs.putUChar("ceil", s.ceilingPct);
    prefs.putUShort("hold", s.holdMs);
    prefs.putUChar("tofn", s.tofSamples);
    prefs.putUShort("tofb", s.tofBudgetMs);
    prefs.putUChar("micg", s.micGainX10);
    prefs.putUShort("tgap", s.tapGapMs);
    prefs.putUShort("pxs", s.proxSlowMm);
    prefs.putUShort("pxm", s.proxMediumMm);
    prefs.putUShort("pxf", s.proxFastMm);
    prefs.putUShort("pxc", s.proxCriticalMm);
    prefs.putUShort("pxh", s.proxHystMm);
    prefs.putUChar("pxn", s.proxDebounceN);
    prefs.putUChar("pxcd", s.proxCooldownS);
    prefs.putUShort("pxa", s.proxApproachMmS);
    prefs.putUChar("pxd", s.proxDecisionS);
    prefs.putUChar("pxb", s.proxBudgetMs);
    prefs.end();
}

Settings& get() { return s; }
}  // namespace settings
