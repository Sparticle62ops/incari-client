//! The combat runner: the LLM picks the doctrine, this runs the 20 Hz loop.
//! Face the target, swing on the cooldown reset, strafe between swings, keep
//! the shield up against incoming damage, and disengage at the thresholds.
//! The per-mob doctrines encode vanilla tactics, including the Java-specific
//! corrections: skeletons fire faster up close, a creeper's fuse cancels past
//! 7 blocks (not 6), and an axe hit disables the shield.

use crate::perception::{Threat, ThreatState};
use crate::schema::Doctrine;

/// No fights below this hp. Retreat, don't trade.
pub const HP_FLOOR: f32 = 8.0;
/// Unarmored every hit lands full, so the floor sits higher.
pub const HP_FLOOR_UNARMORED: f32 = 12.0;
/// At 6 food sprinting is gone and there is no escaping a creeper or a chase,
/// so the no-fight floor is 8. auto_eat stays well above it (14 to 16) so the
/// floor is never actually tested.
pub const FOOD_FLOOR: u8 = 8;
/// Back off this far from a lit creeper: the fuse cancels past 7 blocks, so
/// 7 to 8 clears it with margin.
pub const CREEPER_SAFE_BLOCKS: f64 = 7.5;

#[derive(Debug, Clone, PartialEq)]
pub struct CombatState {
    pub target: u64,
    pub doctrine: Doctrine,
    pub hits: u32,
    pub started_tick: u64,
}

#[derive(Debug, Clone, PartialEq)]
pub enum Decision {
    /// One cooldown-timed swing. `drop_shield_briefly` is true only when the
    /// shield may come down for the swing instant (skeleton rush); against
    /// axe wielders it stays down entirely and never goes up.
    Swing {
        crit: bool,
        drop_shield_briefly: bool,
    },
    /// Side-strafe between swings; sprint for the creepers' hit-and-run.
    Strafe {
        right: bool,
        sprint: bool,
    },
    ShieldUp,
    /// Sprint back `blocks` (creeper fuse) after checking what is behind.
    BackOff {
        blocks: f64,
    },
    StepIn,
    PillarUp,
    /// Stop fighting this target: it died, vanished, or its state says stop.
    Disengage {
        why: &'static str,
    },
    /// Get out: hp or food below the floor.
    Retreat,
}

/// The no-fight hp floor for the current armor state.
pub fn retreat_floor(armored: bool) -> f32 {
    if armored {
        HP_FLOOR
    } else {
        HP_FLOOR_UNARMORED
    }
}

/// Baby zombies are about 0.975 blocks tall: aim below the standing-eye line.
pub fn aim_low(kind: &str) -> bool {
    kind.contains("baby")
}

/// Whether raising the shield is worth anything against this mob. An axe hit
/// disables the shield for a few seconds, so against axe wielders the shield
/// stays down and the fight is pure strafe-and-swing.
pub fn shield_usable(kind: &str) -> bool {
    !matches!(kind, "vindicator" | "piglin_brute" | "zoglin" | "hoglin")
}

/// Pick the doctrine for one target from the mob kind and the agent's state.
pub fn choose_doctrine(kind: &str, hp: f32, food: u8, armored: bool) -> Doctrine {
    if hp < retreat_floor(armored) || food < FOOD_FLOOR {
        return Doctrine::Retreat;
    }
    if kind.contains("baby") {
        return Doctrine::Rush;
    }
    match kind {
        "creeper" => Doctrine::Kite,
        "skeleton" | "stray" => Doctrine::Block,
        "witch" => Doctrine::Kite,
        "pillager" => Doctrine::Block,
        "vindicator" | "piglin_brute" => Doctrine::Rush,
        "enderman" => Doctrine::Retreat,
        "phantom" => Doctrine::Kite,
        _ => Doctrine::Kite,
    }
}

/// One 20 Hz tick of the combat loop. `cooldown` is the melee charge meter
/// (1.0 = a full-cooldown swing is ready); `poisoned` is a potion effect on
/// the agent.
#[allow(clippy::too_many_arguments)]
pub fn combat_tick(
    st: &CombatState,
    kind: &str,
    cooldown: f32,
    target: Option<&Threat>,
    hp: f32,
    food: u8,
    armored: bool,
    shield_up: bool,
    poisoned: bool,
) -> Decision {
    if hp < retreat_floor(armored) {
        return Decision::Retreat;
    }
    if food < FOOD_FLOOR {
        return Decision::Retreat;
    }
    let Some(t) = target else {
        return Decision::Disengage { why: "target gone" };
    };
    if poisoned {
        // Splash potions ignore the shield and poison out-trades any hit:
        // disengage, drink milk or wait it out behind cover.
        return Decision::Disengage {
            why: "poisoned: never tank a potion",
        };
    }
    if t.state == ThreatState::EndermanStare {
        return Decision::Disengage {
            why: "never look at an enderman",
        };
    }
    if let ThreatState::CreeperFuse(_) = t.state {
        return Decision::BackOff {
            blocks: CREEPER_SAFE_BLOCKS,
        };
    }
    match st.doctrine {
        Doctrine::Retreat => Decision::Retreat,
        Doctrine::Pillar => {
            if t.dist < 3.0 {
                Decision::PillarUp
            } else if cooldown >= 1.0 {
                swing(kind)
            } else {
                Decision::Strafe {
                    right: st.hits.is_multiple_of(2),
                    sprint: false,
                }
            }
        }
        Doctrine::Rush => {
            if cooldown >= 1.0 {
                swing(kind)
            } else {
                Decision::StepIn
            }
        }
        Doctrine::Block => {
            if cooldown >= 1.0 {
                // Skeletons fire faster up close in vanilla Java: the shield
                // drops only for the instant of a full-cooldown swing.
                swing(kind)
            } else if !shield_up && shield_usable(kind) {
                Decision::ShieldUp
            } else {
                Decision::Strafe {
                    right: st.hits.is_multiple_of(2),
                    sprint: false,
                }
            }
        }
        Doctrine::Kite => {
            if cooldown >= 1.0 {
                swing(kind)
            } else {
                Decision::Strafe {
                    right: st.hits.is_multiple_of(2),
                    sprint: kind == "creeper",
                }
            }
        }
    }
}

fn swing(kind: &str) -> Decision {
    Decision::Swing {
        crit: false,
        drop_shield_briefly: shield_usable(kind),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn threat(kind: &str, dist: f32, state: ThreatState) -> Threat {
        Threat {
            id: 7,
            kind: kind.to_string(),
            dist,
            can_see: true,
            state,
        }
    }

    fn st(doctrine: Doctrine) -> CombatState {
        CombatState {
            target: 7,
            doctrine,
            hits: 0,
            started_tick: 0,
        }
    }

    #[test]
    fn creeper_fuse_backs_off_seven_to_eight() {
        let lit = threat("creeper", 2.5, ThreatState::CreeperFuse(1.4));
        let d = combat_tick(
            &st(Doctrine::Kite),
            "creeper",
            1.0,
            Some(&lit),
            20.0,
            20,
            true,
            false,
            false,
        );
        assert_eq!(
            d,
            Decision::BackOff {
                blocks: CREEPER_SAFE_BLOCKS
            }
        );
        let back = match d {
            Decision::BackOff { blocks } => blocks,
            other => panic!("expected BackOff, got {other:?}"),
        };
        assert!((7.0..=8.0).contains(&back), "fuse cancels past 7, not 6");
        // Fuse not yet critical: normal kite behavior.
        let far = threat("creeper", 9.0, ThreatState::None);
        let d = combat_tick(
            &st(Doctrine::Kite),
            "creeper",
            0.5,
            Some(&far),
            20.0,
            20,
            true,
            false,
            false,
        );
        assert!(matches!(d, Decision::Strafe { .. }));
    }

    #[test]
    fn skeleton_rush_keeps_the_shield_up_until_the_swing() {
        let skel = threat("skeleton", 6.0, ThreatState::SkeletonDraw);
        // Between swings: shield up, never dropped.
        let d = combat_tick(
            &st(Doctrine::Block),
            "skeleton",
            0.3,
            Some(&skel),
            20.0,
            20,
            true,
            false,
            false,
        );
        assert_eq!(d, Decision::ShieldUp);
        // At the swing: one brief drop, then the runtime re-raises.
        let d = combat_tick(
            &st(Doctrine::Block),
            "skeleton",
            1.0,
            Some(&skel),
            20.0,
            20,
            true,
            false,
            false,
        );
        assert_eq!(
            d,
            Decision::Swing {
                crit: false,
                drop_shield_briefly: true
            }
        );
    }

    #[test]
    fn axe_wielders_never_get_a_shield() {
        let vin = threat("vindicator", 2.0, ThreatState::None);
        assert!(!shield_usable("vindicator"));
        let d = combat_tick(
            &st(Doctrine::Rush),
            "vindicator",
            1.0,
            Some(&vin),
            20.0,
            20,
            true,
            false,
            false,
        );
        assert_eq!(
            d,
            Decision::Swing {
                crit: false,
                drop_shield_briefly: false
            }
        );
    }

    #[test]
    fn floors_force_retreat() {
        let mob = threat("zombie", 2.0, ThreatState::None);
        // Food floor is 8: at 7 there is no sprint to escape with.
        let d = combat_tick(
            &st(Doctrine::Kite),
            "zombie",
            1.0,
            Some(&mob),
            20.0,
            7,
            true,
            false,
            false,
        );
        assert_eq!(d, Decision::Retreat);
        // Armored: 8 hp is the floor.
        assert_eq!(
            combat_tick(
                &st(Doctrine::Kite),
                "zombie",
                1.0,
                Some(&mob),
                7.9,
                20,
                true,
                false,
                false
            ),
            Decision::Retreat
        );
        assert!(matches!(
            combat_tick(
                &st(Doctrine::Kite),
                "zombie",
                1.0,
                Some(&mob),
                8.0,
                20,
                true,
                false,
                false
            ),
            Decision::Swing { .. }
        ));
        // Unarmored: the floor is 12.
        assert_eq!(
            combat_tick(
                &st(Doctrine::Kite),
                "zombie",
                1.0,
                Some(&mob),
                11.0,
                20,
                false,
                false,
                false
            ),
            Decision::Retreat
        );
        assert!(matches!(
            combat_tick(
                &st(Doctrine::Kite),
                "zombie",
                1.0,
                Some(&mob),
                12.0,
                20,
                false,
                false,
                false
            ),
            Decision::Swing { .. }
        ));
    }

    #[test]
    fn poison_and_endermen_are_never_fought() {
        let witch = threat("witch", 8.0, ThreatState::None);
        let d = combat_tick(
            &st(Doctrine::Kite),
            "witch",
            1.0,
            Some(&witch),
            20.0,
            20,
            true,
            false,
            true,
        );
        assert_eq!(
            d,
            Decision::Disengage {
                why: "poisoned: never tank a potion"
            }
        );
        let endy = threat("enderman", 5.0, ThreatState::EndermanStare);
        let d = combat_tick(
            &st(Doctrine::Kite),
            "enderman",
            1.0,
            Some(&endy),
            20.0,
            20,
            true,
            false,
            false,
        );
        assert!(matches!(d, Decision::Disengage { .. }));
        // And doctrine choice refuses endermen outright.
        assert_eq!(
            choose_doctrine("enderman", 20.0, 20, true),
            Doctrine::Retreat
        );
    }

    #[test]
    fn baby_zombies_rush_and_aim_low() {
        assert_eq!(
            choose_doctrine("baby_zombie", 20.0, 20, true),
            Doctrine::Rush
        );
        assert!(aim_low("baby_zombie"));
        assert!(!aim_low("zombie"));
    }

    #[test]
    fn missing_target_disengages() {
        let d = combat_tick(
            &st(Doctrine::Kite),
            "zombie",
            1.0,
            None,
            20.0,
            20,
            true,
            false,
            false,
        );
        assert_eq!(d, Decision::Disengage { why: "target gone" });
    }
}

/// Reach for aura swings, vanilla melee.
pub const AURA_REACH: f32 = 3.0;

/// Whether a mob kind is a valid aura target. ONLY aggressive mobs qualify.
/// Neutral mobs that aggro on hit are hard-excluded because one accidental
/// swing is a disaster: an enderman teleports and aggros, a zombified piglin
/// angers the whole group, and villagers, traders, golems and players are
/// never fights. A provoked enderman stays excluded too: doctrine says
/// retreat, not swing at a teleporter.
pub fn aura_valid(kind: &str) -> bool {
    const NEVER: [&str; 6] = [
        "villager",
        "wandering_trader",
        "iron_golem",
        "snow_golem",
        "zombified_piglin",
        "enderman",
    ];
    if NEVER.iter().any(|k| kind.contains(k)) || kind.contains("player") {
        return false;
    }
    const AGGRESSIVE: [&str; 20] = [
        "zombie",
        "husk",
        "drowned",
        "skeleton",
        "stray",
        "bogged",
        "creeper",
        "spider",
        "silverfish",
        "witch",
        "pillager",
        "vindicator",
        "evoker",
        "ravager",
        "vex",
        "slime",
        "magma_cube",
        "phantom",
        "blaze",
        "hoglin",
    ];
    AGGRESSIVE.iter().any(|k| kind.contains(k))
}

#[derive(Debug, Clone, PartialEq)]
pub enum AuraAction {
    /// KillAura: sweep the nearest valid target in reach.
    Swing { target: u64 },
    /// TriggerBot: the crosshair is already on a valid target with a full
    /// meter, so click. Never snaps aim anywhere.
    Trigger { target: u64 },
}

/// One aura tick over the threat list. The floors govern here too: below the
/// hp or food floor the aura does nothing and the doctrine loop retreats.
/// The threat list must already be filtered to hostile mobs by the snapshot;
/// this adds the kind allowlist on top.
pub fn aura_tick(
    threats: &[Threat],
    cooldown: f32,
    crosshair_entity: Option<u64>,
    hp: f32,
    food: u8,
    armored: bool,
) -> Option<AuraAction> {
    if hp < retreat_floor(armored) || food < FOOD_FLOOR {
        return None;
    }
    if cooldown >= 1.0
        && let Some(id) = crosshair_entity
        && let Some(t) = threats.iter().find(|t| t.id == id)
        && aura_valid(&t.kind)
        && t.dist <= AURA_REACH
    {
        return Some(AuraAction::Trigger { target: id });
    }
    let target = threats
        .iter()
        .filter(|t| aura_valid(&t.kind) && t.dist <= AURA_REACH)
        .min_by(|a, b| a.dist.partial_cmp(&b.dist).unwrap())?;
    if cooldown >= 1.0 {
        Some(AuraAction::Swing { target: target.id })
    } else {
        None
    }
}

#[cfg(test)]
mod aura_tests {
    use super::*;

    fn t(id: u64, kind: &str, dist: f32) -> Threat {
        Threat {
            id,
            kind: kind.to_string(),
            dist,
            can_see: true,
            state: ThreatState::None,
        }
    }

    #[test]
    fn aura_never_hits_villagers_or_neutral_aggro_mobs() {
        let threats = vec![
            t(1, "villager", 1.5),
            t(2, "iron_golem", 2.0),
            t(3, "zombified_piglin", 2.5),
            t(4, "enderman", 1.0),
            t(5, "wandering_trader", 1.2),
        ];
        assert_eq!(aura_tick(&threats, 1.0, None, 20.0, 20, true), None);
        for kind in [
            "villager",
            "iron_golem",
            "zombified_piglin",
            "enderman",
            "player",
        ] {
            assert!(!aura_valid(kind), "{kind} must never be an aura target");
        }
    }

    #[test]
    fn aura_sweeps_the_nearest_aggressive_mob() {
        let threats = vec![
            t(1, "zombie", 2.8),
            t(2, "villager", 1.0),
            t(3, "skeleton", 2.2),
        ];
        let a = aura_tick(&threats, 1.0, None, 20.0, 20, true).unwrap();
        assert_eq!(
            a,
            AuraAction::Swing { target: 3 },
            "skeleton at 2.2 beats zombie at 2.8; villager filtered"
        );
        // Not on cooldown: nothing.
        assert_eq!(aura_tick(&threats, 0.4, None, 20.0, 20, true), None);
    }

    #[test]
    fn triggerbot_fires_only_on_crosshair_and_full_meter() {
        let threats = vec![t(1, "zombie", 2.0), t(2, "husk", 1.5)];
        // Crosshair on the husk, meter full: trigger on the husk.
        assert_eq!(
            aura_tick(&threats, 1.0, Some(2), 20.0, 20, true),
            Some(AuraAction::Trigger { target: 2 })
        );
        // Crosshair on a villager: no fire, and KillAura takes over instead.
        assert_eq!(
            aura_tick(&threats, 1.0, Some(7), 20.0, 20, true),
            Some(AuraAction::Swing { target: 2 })
        );
        // Meter not full: nothing fires even on a valid crosshair.
        assert_eq!(aura_tick(&threats, 0.5, Some(2), 20.0, 20, true), None);
    }

    #[test]
    fn floors_stop_the_aura() {
        let threats = vec![t(1, "zombie", 2.0)];
        assert_eq!(aura_tick(&threats, 1.0, None, 7.9, 20, true), None);
        assert_eq!(aura_tick(&threats, 1.0, None, 20.0, 7, true), None);
        // Unarmored floor is 12.
        assert_eq!(aura_tick(&threats, 1.0, None, 11.0, 20, false), None);
    }
}
