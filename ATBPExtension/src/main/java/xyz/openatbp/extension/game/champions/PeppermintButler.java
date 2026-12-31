package xyz.openatbp.extension.game.champions;

import java.awt.geom.Line2D;
import java.awt.geom.Point2D;

import com.fasterxml.jackson.databind.JsonNode;

import com.smartfoxserver.v2.entities.User;

import xyz.openatbp.extension.*;
import xyz.openatbp.extension.game.*;
import xyz.openatbp.extension.game.actors.Actor;
import xyz.openatbp.extension.game.actors.UserActor;
import xyz.openatbp.extension.game.effects.ActorState;
import xyz.openatbp.extension.game.effects.ModifierIntent;
import xyz.openatbp.extension.game.effects.ModifierType;
import xyz.openatbp.extension.pathfinding.PathFinder;

public class PeppermintButler extends UserActor {
    private static final double PASSIVE_HP_REG_PERCENT = 10;
    private static final int PASSIVE_TIME = 1750;
    private static final int PASSIVE_IMMUNITY_DURATION = 2000;

    private static final int Q_DURATION = 5000;
    private static final int Q_STUN_DURATION = 2000;
    private static final int Q_STUN_DURATION_FERAL = 2000;
    private static final int Q_BLIND_DURATION = 150;

    private static final int W_SPEED = 15;
    private static final int W_DASH_DELAY = 500;
    private static final int W_GLOBAL_CD = 500;

    private static final double E_ATTACKSPEED_PERCENT = 0.3d;
    private static final double E_ATTACK_DAMAGE_PERCENT = 0.3d;
    private static final double E_SPEED_PERCENT = 0.25;
    private static final double E_RANGE_VALUE = 0.5d;
    public static final int PASSIVE_ACTIVATION_DELAY = 500;

    private final String PASSIVE_REGEN_ID;
    private final String E_AS_ID;
    private final String E_AD_ID;
    private final String E_SPEED_ID;
    private final String E_RANGE_ID;

    private int timeStopped = 0;
    private boolean qActive = false;
    private boolean ultActive = false;
    private long qStartTime = 0;
    private long ultStartTime = 0;

    private static final int E_DURATION = 7000;

    private boolean wActivated = false;
    int dashDurationMs = 0;
    private Long wStartTime;
    private Point2D dashDestination;
    private boolean dashStarted = false;
    private boolean passiveRunnableScheduled = false;
    private boolean passiveActive = false;
    private boolean disableQOnPoly = false;

    private enum Form {
        NORMAL,
        FERAL
    }

    private Form form = Form.NORMAL;

    public PeppermintButler(User u, ATBPExtension parentExt) {
        super(u, parentExt);
        this.hasCustomSwapToPoly = true;
        this.hasCustomSwapFromPoly = true;
        PASSIVE_REGEN_ID = id + "_pepbut_passive_regen";
        E_AS_ID = id + "_pepbut_e_as";
        E_AD_ID = id + "_pepbut_e_ad";
        E_SPEED_ID = id + "_pepbut_e_speed";
        E_RANGE_ID = id + "_pepbut_e_range";
    }

    @Override
    public void update(int msRan) {
        super.update(msRan);
        if (ultActive && System.currentTimeMillis() - ultStartTime >= E_DURATION) {
            endUlt();
        }
        if (qActive && System.currentTimeMillis() - qStartTime >= Q_DURATION) {
            qActive = false;
            disableQOnPoly = false;
        }

        if (countPassiveTimeToActivation() && timeStopped < PASSIVE_TIME && !passiveActive) {
            timeStopped += 100;
        } else if (!countPassiveTimeToActivation()) timeStopped = 0;

        if (!countPassiveTimeToActivation() && passiveActive) {
            endPepPassive();
        }
        if (timeStopped >= PASSIVE_TIME && !passiveRunnableScheduled) {
            passiveRunnableScheduled = true;
            ExtensionCommands.actorAnimate(parentExt, room, id, "passive", 500, false);
            Runnable activatePassive =
                    () -> {
                        if (timeStopped >= PASSIVE_TIME) {
                            passiveActive = true;

                            ExtensionCommands.actorAnimate(
                                    parentExt, room, id, "passive_idle", 1000 * 60 * 15, true);
                            ExtensionCommands.playSound(
                                    parentExt, player, id, "sfx_pepbut_invis_hide", location);
                            effectManager.setState(ActorState.STEALTH, true);
                            effectManager.setState(ActorState.INVISIBLE, true);
                            effectManager.addEffect(
                                    PASSIVE_REGEN_ID,
                                    "healthRegen",
                                    PASSIVE_HP_REG_PERCENT,
                                    ModifierType.MULTIPLICATIVE,
                                    ModifierIntent.BUFF,
                                    1000 * 60 * 15);
                        } else {
                            passiveRunnableScheduled = false;
                        }
                    };
            scheduleTask(activatePassive, PASSIVE_ACTIVATION_DELAY);
        }

        if (this.qActive && !disableQOnPoly) {
            RoomHandler handler = parentExt.getRoomHandler(room.getName());
            for (Actor a : Champion.getActorsInRadius(handler, this.location, 3f)) {
                if (isNeitherStructureNorAlly(a) && a.isNotLeaping()) {
                    a.getEffectManager()
                            .addState(
                                    ActorState.BLINDED, id + "_pep_w_blind", 0d, Q_BLIND_DURATION);
                }

                if (isNeitherTowerNorAlly(a) && a.isNotLeaping()) {
                    JsonNode spellData = this.parentExt.getAttackData(this.avatar, "spell1");
                    double damage = this.getSpellDamage(spellData, false) / 10d;
                    a.addToDamageQueue(this, damage, spellData, true);
                }
            }
        }

        if (wActivated && System.currentTimeMillis() - wStartTime >= W_DASH_DELAY && !dashStarted) {
            dashStarted = true;

            RoomHandler rh = parentExt.getRoomHandler(room.getName());
            PathFinder pf = rh.getPathFinder();

            dashDestination = pf.getDashPoint(this, new Line2D.Float(location, dashDestination));
            double time = location.distance(dashDestination) / W_SPEED;
            dashDurationMs = (int) (time * 1000);

            DashContext ctx =
                    new DashContext.Builder(location, dashDestination, (float) W_SPEED)
                            .isLeap(true)
                            .canBeRedirected(false)
                            .onEnd(this::wEnd)
                            .build();
            startDash(ctx);

            ExtensionCommands.playSound(parentExt, room, id, "sfx_pepbut_dig", location);
            ExtensionCommands.actorAnimate(parentExt, room, id, "spell2b", dashDurationMs, true);
            ExtensionCommands.createActorFX(
                    parentExt,
                    room,
                    id,
                    "pepbut_dig_rocks",
                    dashDurationMs,
                    id + "_digRocks",
                    true,
                    "",
                    true,
                    false,
                    team);
        }

        if (dashStarted && movePointsToDest != null && !movePointsToDest.isEmpty()) {
            Point2D newDest = movePointsToDest.get(movePointsToDest.size() - 1);

            if (!newDest.equals(dashDestination)) {
                removeWRing();
                createWRing(movePointsToDest.get(movePointsToDest.size() - 1));
                dashDestination = newDest;
            }
        }
    }

    private void removeEEffects() {
        effectManager.removeAllEffectsById(E_AS_ID);
        effectManager.removeAllEffectsById(E_AD_ID);
        effectManager.removeAllEffectsById(E_SPEED_ID);
        effectManager.removeAllEffectsById(E_RANGE_ID);
    }

    private void removePassiveEffect() {
        effectManager.removeAllEffectsById(PASSIVE_REGEN_ID);
    }

    private void wEnd() {
        performWAttack();
        handleWCD();
    }

    private boolean countPassiveTimeToActivation() {
        return !isMoving && !qActive && !isCapturingAltar() && !dead && form != Form.FERAL;
    }

    private void endPepPassive() {
        timeStopped = 0;
        passiveActive = false;
        passiveRunnableScheduled = false;

        if (isMoving) {
            ExtensionCommands.actorAnimate(parentExt, room, id, "run", 1, false);
        }
        removePassiveEffect();
        effectManager.setState(ActorState.STEALTH, false);
        effectManager.setState(ActorState.INVISIBLE, false);

        ExtensionCommands.playSound(parentExt, room, id, "sfx_pepbut_invis_reveal", location);

        ExtensionCommands.createActorFX(
                parentExt,
                room,
                id,
                "statusEffect_immunity",
                PASSIVE_IMMUNITY_DURATION,
                id + "_Immunity",
                true,
                "displayBar",
                false,
                false,
                team);
        effectManager.addState(
                ActorState.IMMUNITY, id + "_pep_passive_immunity", 0d, PASSIVE_IMMUNITY_DURATION);
    }

    @Override
    public void customSwapToPoly() {
        super.customSwapToPoly();
        if (this.form == Form.FERAL) {
            ExtensionCommands.removeFx(this.parentExt, this.room, this.id + "ultHandL");
            ExtensionCommands.removeFx(this.parentExt, this.room, this.id + "ultHandR");
        }

        if (qActive) {
            disableQOnPoly = true;
            ExtensionCommands.removeFx(parentExt, room, id + "_qRing");
            ExtensionCommands.removeFx(parentExt, room, id + "_aoe");
        }
    }

    @Override
    public void customSwapFromPoly() {
        if (this.form == Form.FERAL) {
            swapAsset(true);
            int timeElapsed = (int) (System.currentTimeMillis() - this.ultStartTime);
            int remainingTime = E_DURATION - timeElapsed;
            ExtensionCommands.createActorFX(
                    this.parentExt,
                    this.room,
                    this.id,
                    "marceline_beast_crit_hand",
                    remainingTime,
                    this.id + "ultHandL",
                    true,
                    "Bip001 L Hand",
                    true,
                    false,
                    this.team);
            ExtensionCommands.createActorFX(
                    this.parentExt,
                    this.room,
                    this.id,
                    "marceline_beast_crit_hand",
                    remainingTime,
                    this.id + "ultHandR",
                    true,
                    "Bip001 R Hand",
                    true,
                    false,
                    this.team);
        } else {
            swapAsset(false);
        }
        if (qActive) {
            disableQOnPoly = false;
            int remainingQ = (int) (Q_DURATION - (System.currentTimeMillis() - qStartTime));

            ExtensionCommands.createActorFX(
                    parentExt,
                    room,
                    id,
                    "fx_target_ring_3",
                    remainingQ,
                    id + "_qRing",
                    true,
                    "",
                    true,
                    true,
                    team);
            ExtensionCommands.createActorFX(
                    parentExt,
                    room,
                    id,
                    "pepbut_aoe",
                    remainingQ,
                    id + "_aoe",
                    true,
                    "",
                    true,
                    false,
                    team);
        }
    }

    @Override
    public void attack(Actor a) {
        super.attack(a);
        if (passiveActive) endPepPassive();
        timeStopped = 0;
        ExtensionCommands.createActorFX(
                this.parentExt,
                this.room,
                this.id,
                "pepbut_punch_sparks",
                1000,
                this.id,
                true,
                "",
                true,
                false,
                this.team);
    }

    @Override
    public boolean damaged(Actor a, int damage, JsonNode attackData) {
        if (passiveActive) endPepPassive();
        timeStopped = 0;
        return super.damaged(a, damage, attackData);
    }

    @Override
    public void die(Actor a) {
        super.die(a);
        if (this.ultActive) {
            endUlt();
            ExtensionCommands.removeFx(this.parentExt, this.room, this.id + "ultHandL");
            ExtensionCommands.removeFx(this.parentExt, this.room, this.id + "ultHandR");
        }

        if (this.qActive) {
            qActive = false;
            disableQOnPoly = false;
            ExtensionCommands.removeFx(this.parentExt, this.room, this.id + "_qRing");
            ExtensionCommands.removeFx(this.parentExt, this.room, this.id + "_aoe");
        }
    }

    @Override
    public boolean canUseAbility(int ability) {
        if (ultActive) return false;
        return super.canUseAbility(ability);
    }

    @Override
    public void useAbility(
            int ability,
            JsonNode spellData,
            int cooldown,
            int gCooldown,
            int castDelay,
            Point2D dest) {
        if (passiveActive) endPepPassive();
        timeStopped = 0;
        switch (ability) {
            case 1:
                canCast[0] = false;
                qActive = true;
                try {
                    playSoundWithChance("vo/vo_pepbut.q", 50);

                    this.qStartTime = System.currentTimeMillis();
                    ExtensionCommands.createActorFX(
                            this.parentExt,
                            this.room,
                            this.id,
                            "fx_target_ring_3",
                            Q_DURATION,
                            this.id + "_qRing",
                            true,
                            "",
                            true,
                            true,
                            this.team);
                    ExtensionCommands.createActorFX(
                            this.parentExt,
                            this.room,
                            this.id,
                            "pepbut_aoe",
                            Q_DURATION,
                            this.id + "_aoe",
                            true,
                            "",
                            true,
                            false,
                            this.team);
                    ExtensionCommands.playSound(parentExt, room, id, "sfx_pepbut_aoe", location);
                } catch (Exception exception) {
                    logExceptionMessage(avatar, ability);
                    exception.printStackTrace();
                }
                ExtensionCommands.actorAbilityResponse(
                        this.parentExt,
                        this.player,
                        "q",
                        true,
                        getReducedCooldown(cooldown),
                        gCooldown);
                int delay = getReducedCooldown(cooldown);
                scheduleTask(abilityRunnable(ability, spellData, cooldown, gCooldown, dest), delay);
                break;
            case 2:
                canCast[1] = false;
                wActivated = true;
                wStartTime = System.currentTimeMillis();
                dashDestination = dest;
                stopMoving(W_DASH_DELAY);
                createWRing(dashDestination);

                String feralHohoVo = "vo/vo_pepbut_zombie_hoho";
                String defaultVo = SkinData.getPeppermintButlerWHohoVO(avatar);
                String wHohoVO = form == Form.FERAL ? feralHohoVo : defaultVo;

                playSoundWithChance(wHohoVO, 50);

                break;
            case 3:
                canCast[2] = false;
                try {
                    ExtensionCommands.playSound(
                            this.parentExt, this.room, this.id, "sfx_pepbut_feral", this.location);
                    Runnable activation =
                            () -> {
                                this.ultActive = true;
                                this.ultStartTime = System.currentTimeMillis();
                                this.attackCooldown = 0;
                                this.form = Form.FERAL;

                                effectManager.addEffect(
                                        E_SPEED_ID,
                                        "speed",
                                        E_SPEED_PERCENT,
                                        ModifierType.MULTIPLICATIVE,
                                        ModifierIntent.BUFF,
                                        E_DURATION);

                                effectManager.addEffect(
                                        E_AS_ID,
                                        "attackSpeed",
                                        E_ATTACKSPEED_PERCENT,
                                        ModifierType.MULTIPLICATIVE,
                                        ModifierIntent.BUFF,
                                        E_DURATION);

                                effectManager.addEffect(
                                        E_AD_ID,
                                        "attackDamage",
                                        E_ATTACK_DAMAGE_PERCENT,
                                        ModifierType.MULTIPLICATIVE,
                                        ModifierIntent.BUFF,
                                        E_DURATION);

                                effectManager.addEffect(
                                        E_RANGE_ID,
                                        "attackRange",
                                        E_RANGE_VALUE,
                                        ModifierType.ADDITIVE,
                                        ModifierIntent.BUFF,
                                        E_DURATION);

                                String eVO = SkinData.getPeppermintButlerEVO(avatar);
                                ExtensionCommands.playSound(
                                        this.parentExt, this.room, this.id, eVO, this.location);
                                swapAsset(true);
                                ExtensionCommands.createActorFX(
                                        this.parentExt,
                                        this.room,
                                        this.id,
                                        "marceline_beast_crit_hand",
                                        E_DURATION,
                                        this.id + "ultHandL",
                                        true,
                                        "Bip001 L Hand",
                                        true,
                                        false,
                                        this.team);
                                ExtensionCommands.createActorFX(
                                        this.parentExt,
                                        this.room,
                                        this.id,
                                        "marceline_beast_crit_hand",
                                        E_DURATION,
                                        this.id + "ultHandR",
                                        true,
                                        "Bip001 R Hand",
                                        true,
                                        false,
                                        this.team);
                                ExtensionCommands.createActorFX(
                                        this.parentExt,
                                        this.room,
                                        this.id,
                                        "pepbut_feral_explosion",
                                        1000,
                                        this.id + "_ultExplosion",
                                        false,
                                        "",
                                        false,
                                        false,
                                        this.team);
                                if (this.qActive) {
                                    this.qActive = false;
                                    ExtensionCommands.removeFx(
                                            this.parentExt, this.room, this.id + "_qRing");
                                    ExtensionCommands.removeFx(
                                            this.parentExt, this.room, this.id + "_aoe");
                                }
                            };
                    scheduleTask(activation, castDelay);
                } catch (Exception exception) {
                    logExceptionMessage(avatar, ability);
                    exception.printStackTrace();
                }
                ExtensionCommands.actorAbilityResponse(
                        parentExt, player, "e", true, getReducedCooldown(cooldown), gCooldown);
                int delay1 = getReducedCooldown(cooldown);
                scheduleTask(
                        abilityRunnable(ability, spellData, cooldown, gCooldown, dest), delay1);
                break;
        }
    }

    @Override
    public boolean canAttack() {
        if (wActivated) return false;
        return super.canAttack();
    }

    private void swapAsset(boolean toFeral) {
        String bundle = toFeral ? "pepbut_feral" : getSkinAssetBundle();
        ExtensionCommands.swapActorAsset(this.parentExt, this.room, this.id, bundle);
    }

    private void endUlt() {
        this.form = Form.NORMAL;
        removeEEffects();
        this.ultActive = false;
        if (!effectManager.hasState(ActorState.POLYMORPH)) { // poly asset swap handled elsewhere
            swapAsset(false);
        }
    }

    private void createWRing(Point2D p) {
        ExtensionCommands.createWorldFX(
                parentExt,
                room,
                id,
                "fx_target_ring_2.5",
                id + "_wRing",
                1500,
                (float) p.getX(),
                (float) p.getY(),
                true,
                team,
                0f);
    }

    private void removeWRing() {
        ExtensionCommands.removeFx(parentExt, room, id + "_wRing");
    }

    private boolean isCapturingAltar() {
        Point2D currentAltar = null;
        Point2D[] altarLocations;

        GameMap gameMap = GameManager.getMap(GameManager.getRoomGroupEnum(room.getGroupId()));

        if (gameMap == GameMap.CANDY_STREETS) {
            altarLocations = new Point2D[3];
            altarLocations[0] = new Point2D.Float(MapData.L2_TOP_ALTAR[0], MapData.L2_TOP_ALTAR[1]);
            altarLocations[1] = new Point2D.Float(0f, 0f);
            altarLocations[2] = new Point2D.Float(MapData.L2_BOT_ALTAR[0], MapData.L2_BOT_ALTAR[1]);
        } else {
            altarLocations = new Point2D[2];
            altarLocations[0] = new Point2D.Float(0f, MapData.L1_AALTAR_Z);
            altarLocations[1] = new Point2D.Float(0f, MapData.L1_DALTAR_Z);
        }
        for (Point2D altarLocation : altarLocations) {
            if (this.location.distance(altarLocation) <= 2f) {
                currentAltar = altarLocation;
                break;
            }
        }
        if (currentAltar != null) {
            int altarStatus =
                    this.parentExt.getRoomHandler(this.room.getName()).getAltarStatus(currentAltar);
            return altarStatus < 10;
        }
        return false;
    }

    private void handleWCD() {
        wActivated = false;
        dashStarted = false;

        int baseWCd = ChampionData.getBaseAbilityCooldown(this, 2);
        int reducedCd = getReducedCooldown(baseWCd);

        Runnable enableWCasting = () -> canCast[1] = true;
        scheduleTask(enableWCasting, reducedCd);
        ExtensionCommands.actorAbilityResponse(
                parentExt, player, "w", true, reducedCd, W_GLOBAL_CD);
    }

    private void performWAttack() {
        String defaultBeholdVO = SkinData.getPeppermintButlerWBeholdVO(avatar);
        String feralBeholdVo = "vo/vo_pepbut_zombie_behold";
        String beholdVO = form == Form.FERAL ? feralBeholdVo : defaultBeholdVO;

        playSoundWithChance(beholdVO, 50);

        ExtensionCommands.playSound(parentExt, room, id, "sfx_pepbut_dig_emerge", location);

        ExtensionCommands.actorAnimate(parentExt, room, id, "spell2c", 500, false);

        ExtensionCommands.createWorldFX(
                parentExt,
                room,
                id,
                "pepbut_dig_explode",
                id + "_wExplode",
                1000,
                (float) dashDestination.getX(),
                (float) dashDestination.getY(),
                false,
                team,
                0f);

        if (form == Form.FERAL) {
            ExtensionCommands.createWorldFX(
                    parentExt,
                    room,
                    id,
                    "pepbut_feral_explosion",
                    id + "_wferalExplode",
                    2000,
                    (float) dashDestination.getX(),
                    (float) dashDestination.getY(),
                    false,
                    team,
                    0f);
        }

        RoomHandler handler = parentExt.getRoomHandler(room.getName());

        JsonNode spellData = parentExt.getAttackData(avatar, "spell2");

        for (Actor a : Champion.getActorsInRadius(handler, location, 2.5f)) {
            if (isNeitherStructureNorAlly(a) && a.isNotLeaping()) {
                int STUN_DUR = form == Form.FERAL ? Q_STUN_DURATION_FERAL : Q_STUN_DURATION;
                a.getEffectManager().addState(ActorState.STUNNED, id + "_pep_q_stun", 0d, STUN_DUR);
            }

            if (isNeitherTowerNorAlly(a) && a.isNotLeaping()) {
                double dmg = getSpellDamage(spellData, true);
                Actor attacker = PeppermintButler.this;

                a.addToDamageQueue(attacker, dmg, spellData, false);
            }
        }
    }

    private PeppermintAbilityRunnable abilityRunnable(
            int ability, JsonNode spelldata, int cooldown, int gCooldown, Point2D dest) {
        return new PeppermintAbilityRunnable(ability, spelldata, cooldown, gCooldown, dest);
    }

    private class PeppermintAbilityRunnable extends AbilityRunnable {

        public PeppermintAbilityRunnable(
                int ability, JsonNode spellData, int cooldown, int gCooldown, Point2D dest) {
            super(ability, spellData, cooldown, gCooldown, dest);
        }

        @Override
        protected void spellQ() {
            canCast[0] = true;
        }

        @Override
        protected void spellW() {}

        @Override
        protected void spellE() {
            canCast[2] = true;
        }

        @Override
        protected void spellPassive() {}
    }
}
