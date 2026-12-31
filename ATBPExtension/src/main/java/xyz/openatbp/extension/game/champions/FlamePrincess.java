package xyz.openatbp.extension.game.champions;

import java.awt.geom.Line2D;
import java.awt.geom.Point2D;
import java.util.List;
import java.util.stream.Collectors;

import com.fasterxml.jackson.databind.JsonNode;

import com.smartfoxserver.v2.entities.User;

import xyz.openatbp.extension.*;
import xyz.openatbp.extension.game.*;
import xyz.openatbp.extension.game.actors.Actor;
import xyz.openatbp.extension.game.actors.Bot;
import xyz.openatbp.extension.game.actors.UserActor;
import xyz.openatbp.extension.game.effects.ActorState;
import xyz.openatbp.extension.pathfinding.PathFinder;

public class FlamePrincess extends UserActor {

    private static final int PASSIVE_COOLDOWN = 18000;

    private static final int Q_GLOBAL_COOLDOWN = 250;
    private static final double Q_BURST_DMG_RATIO = 1.25;
    private static final int Q_BURST_RECTANGLE_LENGTH = 5;
    private static final int Q_BURST_RECTANGLE_WIDTH = 2;

    public static final int W_POLY_DURATION = 2000;
    private static final int W_CAST_DELAY = 1000;
    private static final int W_INITIAL_DAMAGE = 35;
    private static final float W_INITIAL_DAMAGE_RATIO = 0.3f;

    private static final int E_DASH_COOLDOWN = 350;
    private static final int E_DURATION = 5000;
    private static final int E_DASH_SPEED = 15;
    public static final double CRIT_DAMAGE_RATIO = 1.4;

    private boolean passiveEnabled = false;
    private long lastPassiveUsage = 0;
    private int ultUses = 0;
    private int dashTime = 0;
    private boolean wUsed = false;
    private long ultStartTime = 0;
    private long lastPolymorphTime = 0;
    private float fpScale = 1;
    private boolean disableUltOnPoly = false;

    private enum Form {
        NORMAL,
        ULT
    }

    private Form form = Form.NORMAL;

    public FlamePrincess(User u, ATBPExtension parentExt) {
        super(u, parentExt);
        this.hasCustomSwapToPoly = true;
        this.hasCustomSwapFromPoly = true;
    }

    @Override
    public void update(int msRan) {
        super.update(msRan);
        if (this.form == Form.ULT && System.currentTimeMillis() - this.ultStartTime >= E_DURATION) {
            canCast[2] = false; // to be on the safe side :D
            endUlt();
        }
        if (this.form == Form.ULT && !disableUltOnPoly) {
            RoomHandler handler = parentExt.getRoomHandler(this.room.getName());
            for (Actor a : Champion.getActorsInRadius(handler, this.location, 2)) {
                if (a.getTeam() != this.team && isNeitherTowerNorAlly(a) && a.isNotLeaping()) {
                    JsonNode attackData = this.parentExt.getAttackData(getAvatar(), "spell3");
                    double damage = (double) this.getSpellDamage(attackData, false) / 10;
                    a.addToDamageQueue(this, damage, attackData, true);
                    handlePassive();
                }
            }
        }
        if (System.currentTimeMillis() - lastPolymorphTime <= W_POLY_DURATION) {
            for (Actor a : this.parentExt.getRoomHandler(this.room.getName()).getPlayers()) {
                boolean polymorphActive = a.getEffectManager().hasState(ActorState.POLYMORPH);
                if (polymorphActive) {
                    RoomHandler handler = parentExt.getRoomHandler(room.getName());
                    List<Actor> actorsInRadius =
                            Champion.getActorsInRadius(handler, a.getLocation(), 2f);
                    actorsInRadius.remove(a);

                    for (Actor affectedActor : actorsInRadius) {
                        if (isNeitherStructureNorAlly(affectedActor)
                                && affectedActor.isNotLeaping()) {
                            handlePassive();
                            JsonNode spellData = this.parentExt.getAttackData("flame", "spell2");

                            double damage = getSpellDamage(spellData, false) / 10d;
                            affectedActor.addToDamageQueue(this, damage, spellData, true);
                        }
                    }
                }
            }
        }
    }

    @Override
    public void customSwapToPoly() {
        super.customSwapToPoly();
        if (this.passiveEnabled) {
            ExtensionCommands.removeFx(this.parentExt, this.room, this.id + "_flame_passive");
        }
        if (form == Form.ULT) {
            disableUltOnPoly = true;
            ExtensionCommands.removeFx(parentExt, room, id + "flameE");
        }
        if (this.fpScale == 1.5f) {
            ExtensionCommands.scaleActor(parentExt, room, id, 0.6667f);
            this.fpScale = 1;
        }
    }

    @Override
    public void customSwapFromPoly() {
        String bundle = this.form == Form.ULT ? "flame_ult" : getSkinAssetBundle();
        ExtensionCommands.swapActorAsset(this.parentExt, this.room, this.id, bundle);
        if (form == Form.ULT) {
            this.fpScale = 1.5f;
            disableUltOnPoly = false;
            ExtensionCommands.scaleActor(parentExt, room, id, 1.5f);
            int duration = (int) (E_DURATION - (System.currentTimeMillis() - ultStartTime));
            // idk if should add +500 ms duration in case ult is extended by late dash?
            ExtensionCommands.createActorFX(
                    parentExt,
                    room,
                    id,
                    "flame_princess_ultimate_aoe",
                    duration,
                    id + "flameE",
                    true,
                    "",
                    false,
                    false,
                    team);
        }
        if (this.passiveEnabled) {
            ExtensionCommands.createActorFX(
                    this.parentExt,
                    this.room,
                    this.id,
                    "flame_princess_passive_flames",
                    1000 * 60 * 15,
                    this.id + "_flame_passive",
                    true,
                    "",
                    false,
                    false,
                    this.team);
        }
    }

    @Override
    public void die(Actor a) {
        super.die(a);
        if (this.form == Form.ULT) {
            endUlt();
            ExtensionCommands.removeFx(this.parentExt, this.room, this.id + "flameE");
        }
        if (passiveEnabled) {
            passiveEnabled = false;
            ExtensionCommands.removeFx(this.parentExt, this.room, this.id + "_flame_passive");
            ExtensionCommands.actorAbilityResponse(
                    parentExt, player, "passive", true, PASSIVE_COOLDOWN, 0);
        }
    }

    @Override
    public void attack(Actor a) {
        this.applyStopMovingDuringAttack();
        PassiveAttack passiveAttack = new PassiveAttack(a, this.handleAttack(a));
        scheduleTask(
                new RangedAttack(a, passiveAttack, "flame_princess_projectile"),
                BASIC_ATTACK_DELAY);
    }

    @Override
    public boolean canAttack() {
        boolean notAllowed = System.currentTimeMillis() - this.ultStartTime < 500;
        if (notAllowed) return false;
        return super.canAttack();
    }

    @Override
    public boolean canMove() {
        if (this.wUsed) return false;
        else return super.canMove();
    }

    public void handlePassive() {
        if (canTriggerPassive()) {
            ExtensionCommands.createActorFX(
                    this.parentExt,
                    this.room,
                    this.id,
                    "flame_princess_passive_flames",
                    1000 * 60 * 15,
                    this.id + "_flame_passive",
                    true,
                    "",
                    false,
                    false,
                    this.team);
            ExtensionCommands.playSound(
                    this.parentExt,
                    this.room,
                    this.id,
                    "sfx_flame_princess_passive_ignite",
                    this.location);
            passiveEnabled = true;
        }
    }

    @Override
    public void basicAttackReset() {
        this.attackCooldown = 500;
    }

    @Override
    public void useAbility(
            int ability,
            JsonNode spellData,
            int cooldown,
            int gCooldown,
            int castDelay,
            Point2D dest) {
        switch (ability) {
            case 1:
                this.canCast[0] = false;
                basicAttackReset();
                try {
                    stopMoving();
                    if (getHealth() > 0) {
                        Line2D abilityLine = Champion.createLineTowards(location, dest, 8f);
                        ExtensionCommands.playSound(
                                parentExt,
                                room,
                                this.id,
                                "sfx_flame_princess_cone_of_flame",
                                this.location);

                        String[] qVos = {"vo/vo_flame_princess_q", "vo/vo_flame_princess_q_2"};
                        playSoundWithChance(getRandomVoiceLine(qVos), 50);

                        fireProjectile(
                                new FlameProjectile(
                                        this.parentExt,
                                        this,
                                        abilityLine,
                                        8f,
                                        0.5f,
                                        "projectile_flame_cone"),
                                location,
                                dest,
                                8f);
                    }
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
                scheduleTask(
                        abilityRunnable(ability, spellData, cooldown, gCooldown, dest), gCooldown);
                break;
            case 2:
                this.canCast[1] = false;
                try {
                    stopMoving();
                    this.wUsed = true;
                    ExtensionCommands.createWorldFX(
                            parentExt,
                            room,
                            id,
                            "fx_target_ring_2",
                            "flame_w",
                            1500,
                            (float) dest.getX(),
                            (float) dest.getY(),
                            true,
                            team,
                            0f);

                    ExtensionCommands.playSound(
                            parentExt, room, id, "sfx_flame_princess_projectile_throw", location);
                    playSoundWithChance("vo/vo_flame_princess_w", 50);

                    Runnable fxDelay =
                            () ->
                                    ExtensionCommands.createWorldFX(
                                            this.parentExt,
                                            this.player.getLastJoinedRoom(),
                                            this.id,
                                            "flame_princess_polymorph_fireball",
                                            this.id + "_flame_w_polymorph",
                                            2000,
                                            (float) dest.getX(),
                                            (float) dest.getY(),
                                            false,
                                            this.team,
                                            0f);
                    int delay = 500;
                    scheduleTask(fxDelay, delay);
                } catch (Exception exception) {
                    logExceptionMessage(avatar, ability);
                    exception.printStackTrace();
                }
                ExtensionCommands.actorAbilityResponse(
                        this.parentExt,
                        this.player,
                        "w",
                        true,
                        getReducedCooldown(cooldown),
                        gCooldown);
                scheduleTask(
                        abilityRunnable(ability, spellData, cooldown, gCooldown, dest), castDelay);
                break;
            case 3:
                this.canCast[2] = false;
                if (this.ultUses == 0) {
                    this.ultUses++;
                    this.form = Form.ULT;
                    this.ultStartTime = System.currentTimeMillis();
                    this.stopMoving(castDelay);

                    String[] eVOS = {
                        "vo/vo_flame_princess_e",
                        "vo/vo_flame_princess_e_2",
                        "vo/vo_flame_princess_e_3"
                    };
                    ExtensionCommands.playSound(
                            parentExt, room, id, getRandomVoiceLine(eVOS), location);
                    ExtensionCommands.playSound(
                            parentExt, room, id, "sfx_flame_princess_flame_form", location);
                    ExtensionCommands.swapActorAsset(parentExt, room, id, "flame_ult");
                    ExtensionCommands.createActorFX(
                            parentExt,
                            room,
                            id,
                            "flame_princess_ultimate_aoe",
                            5500,
                            id + "flameE",
                            true,
                            "",
                            true,
                            false,
                            team);
                    ExtensionCommands.addStatusIcon(
                            parentExt,
                            player,
                            "ultDurationIcon",
                            "flame_spell_3_description",
                            "icon_flame_s3",
                            E_DURATION);
                    ExtensionCommands.scaleActor(parentExt, room, id, 1.5f);
                    fpScale = 1.5f;
                    ExtensionCommands.actorAbilityResponse(
                            parentExt, player, "e", true, castDelay, 0);
                    scheduleTask(
                            abilityRunnable(ability, spellData, cooldown, gCooldown, dest),
                            castDelay);
                } else if (ultUses < 5) {
                    ultUses++;

                    RoomHandler rh = parentExt.getRoomHandler(room.getName());
                    PathFinder pathFinder = rh.getPathFinder();

                    Point2D dashPoint =
                            pathFinder.getDashPoint(this, new Line2D.Float(location, dest));

                    double time = location.distance(dashPoint) / E_DASH_SPEED;
                    dashTime = (int) (time * 1000);

                    DashContext ctx =
                            new DashContext.Builder(location, dashPoint, E_DASH_SPEED)
                                    .canBeRedirected(true)
                                    .onInterrupt(this::playInterruptSoundAndIdle)
                                    .build();
                    startDash(ctx);

                    ExtensionCommands.actorAnimate(parentExt, room, id, "run", dashTime, false);
                    int remainingTime = (int) (System.currentTimeMillis() - ultStartTime);

                    if (remainingTime + dashTime > E_DURATION) { // handle last moment dashing
                        int timeNeeded = remainingTime + dashTime - E_DURATION;
                        ultStartTime += timeNeeded; // add time to complete anim
                        ultUses = 5; // disable further dashing
                    }
                    scheduleTask(
                            abilityRunnable(ability, spellData, cooldown, gCooldown, dest),
                            E_DASH_COOLDOWN);
                } else {
                    ExtensionCommands.playSound(
                            parentExt, player, id, "not_allowed_error", new Point2D.Float(0, 0));
                }

                break;
        }
    }

    private int getBaseUltCooldown() {
        return ChampionData.getBaseAbilityCooldown(this, 3);
    }

    private boolean canTriggerPassive() {
        long currentTime = System.currentTimeMillis();
        return !passiveEnabled && currentTime - lastPassiveUsage >= PASSIVE_COOLDOWN;
    }

    private void endUlt() {
        this.form = Form.NORMAL;
        disableUltOnPoly = false;
        if (this.fpScale == 1.5f) {
            ExtensionCommands.scaleActor(parentExt, room, id, 0.6667f);
            this.fpScale = 1;
        }
        if (!effectManager.hasState(ActorState.POLYMORPH)) { // poly asset swap handled elsewhere
            ExtensionCommands.swapActorAsset(parentExt, room, id, getSkinAssetBundle());
        }
        ExtensionCommands.removeFx(parentExt, room, id + "flameE");
        ExtensionCommands.removeStatusIcon(parentExt, player, "ultDurationIcon");
        int delay = getReducedCooldown(getBaseUltCooldown());
        Runnable handleECooldown =
                () -> {
                    this.ultUses = 0;
                    this.canCast[2] = true;
                };
        ExtensionCommands.actorAbilityResponse(parentExt, player, "e", true, delay, 0);
        scheduleTask(handleECooldown, delay);
    }

    private FlameAbilityRunnable abilityRunnable(
            int ability, JsonNode spelldata, int cooldown, int gCooldown, Point2D dest) {
        return new FlameAbilityRunnable(ability, spelldata, cooldown, gCooldown, dest);
    }

    private class FlameAbilityRunnable extends AbilityRunnable {

        public FlameAbilityRunnable(
                int ability, JsonNode spellData, int cooldown, int gCooldown, Point2D dest) {
            super(ability, spellData, cooldown, gCooldown, dest);
        }

        @Override
        protected void spellQ() {
            int delay = getReducedCooldown(cooldown) - Q_GLOBAL_COOLDOWN;
            Runnable enableQCasting = () -> canCast[0] = true;
            scheduleTask(enableQCasting, delay);
        }

        @Override
        protected void spellW() {
            ExtensionCommands.playSound(
                    parentExt, room, "", "sfx_flame_princess_projectile_explode", this.dest);
            wUsed = false;
            RoomHandler roomHandler =
                    parentExt.getRoomHandler(player.getLastJoinedRoom().getName());
            List<Actor> affectedUsers =
                    Champion.getActorsInRadius(roomHandler, this.dest, 2).stream()
                            .filter(a -> a.getTeam() != FlamePrincess.this.team)
                            .collect(Collectors.toList());

            for (Actor a : affectedUsers) {
                if (a instanceof UserActor || a instanceof Bot && a.isNotLeaping()) {
                    a.getEffectManager()
                            .addState(ActorState.POLYMORPH, id + "_fp_poly", 0d, W_POLY_DURATION);

                    lastPolymorphTime = System.currentTimeMillis();
                }
                double newDamage = getSpellDamage(W_INITIAL_DAMAGE, W_INITIAL_DAMAGE_RATIO, true);
                if (isNeitherTowerNorAlly(a) && a.isNotLeaping()) {
                    JsonNode attackData = parentExt.getAttackData(getAvatar(), "spell2");
                    a.addToDamageQueue(FlamePrincess.this, newDamage, attackData, false);
                    handlePassive();
                }
            }

            int delay = getReducedCooldown(cooldown) - W_CAST_DELAY;
            Runnable enableWCasting = () -> canCast[1] = true;
            scheduleTask(enableWCasting, delay);
        }

        @Override
        protected void spellE() {
            if (ultUses < 4) canCast[2] = true;
            if (ultUses == 4) {
                endUlt();
            }
        }

        @Override
        protected void spellPassive() {}
    }

    private class FlameProjectile extends Projectile {

        private boolean hitPlayer = false;

        public FlameProjectile(
                ATBPExtension parentExt,
                UserActor owner,
                Line2D path,
                float speed,
                float offsetDistance,
                String id) {
            super(parentExt, owner, path, speed, offsetDistance, offsetDistance, id);
        }

        @Override
        public void hit(Actor victim) {
            if (this.hitPlayer) return;
            this.hitPlayer = true;
            handlePassive();
            JsonNode attackData = parentExt.getAttackData(getAvatar(), "spell1");
            double damage = getSpellDamage(attackData, true);
            victim.addToDamageQueue(FlamePrincess.this, damage, attackData, false);

            ExtensionCommands.playSound(
                    parentExt, room, "", "sfx_fp_q_explode", victim.getLocation());

            ExtensionCommands.createActorFX(
                    parentExt,
                    room,
                    this.id,
                    "flame_princess_projectile_large_explosion",
                    1000,
                    "flame_explosion",
                    false,
                    "",
                    false,
                    false,
                    team);
            ExtensionCommands.createActorFX(
                    parentExt,
                    room,
                    this.id,
                    "flame_princess_cone_of_flames",
                    1500,
                    "flame_cone",
                    false,
                    "",
                    true,
                    false,
                    team);

            RoomHandler handler = parentExt.getRoomHandler(room.getName());

            Point2D hitPoint = victim.getLocation();
            Point2D endPoint = getBurstEndPoint(hitPoint);

            AbilityShape qRect =
                    AbilityShape.createRectangle(
                            hitPoint, endPoint, Q_BURST_RECTANGLE_LENGTH, Q_BURST_RECTANGLE_WIDTH);

            double burstDamage = damage * Q_BURST_DMG_RATIO;

            List<Actor> nearbyEnemies =
                    Champion.getEnemyActorsInRadius(handler, team, hitPoint, 10f);

            for (Actor actor : nearbyEnemies) {
                if (isNeitherTowerNorAlly(actor)
                        && !actor.equals(victim)
                        && qRect.contains(actor.getLocation(), actor.getCollisionRadius())
                        && actor.isNotLeaping()) {
                    actor.addToDamageQueue(FlamePrincess.this, burstDamage, attackData, false);
                }
            }
            destroy();
        }

        private Point2D getBurstEndPoint(Point2D hitPoint) {
            Point2D origin = startingLocation;

            double dx = hitPoint.getX() - origin.getX();
            double dy = hitPoint.getY() - origin.getY();
            double length = Math.sqrt(dx * dx + dy * dy);
            double unitX = dx / length;
            double unitY = dy / length;
            double extendedX = hitPoint.getX() + Q_BURST_RECTANGLE_LENGTH * unitX;
            double extendedY = hitPoint.getY() + Q_BURST_RECTANGLE_LENGTH * unitY;

            return new Point2D.Double(extendedX, extendedY);
        }
    }

    private class PassiveAttack implements Runnable {

        Actor target;
        boolean crit;

        PassiveAttack(Actor target, boolean crit) {
            this.target = target;
            this.crit = crit;
        }

        @Override
        public void run() {
            double damage = getPlayerStat("attackDamage");
            if (crit) {
                damage *= CRIT_DAMAGE_RATIO;
            }
            new Champion.DelayedAttack(
                            parentExt, FlamePrincess.this, target, (int) damage, "basicAttack")
                    .run();
            if (FlamePrincess.this.passiveEnabled && (target.getActorType() != ActorType.TOWER)) {
                FlamePrincess.this.passiveEnabled = false;
                ExtensionCommands.removeFx(parentExt, room, id + "_flame_passive");
                ExtensionCommands.actorAbilityResponse(
                        parentExt, player, "passive", true, PASSIVE_COOLDOWN, 0);
                lastPassiveUsage = System.currentTimeMillis();
                ExtensionCommands.createActorFX(
                        parentExt,
                        room,
                        target.getId(),
                        "flame_princess_dot",
                        3000,
                        "flame_passive_burn",
                        true,
                        "",
                        false,
                        false,
                        team);

                int passiveDamage = getSpellDamage(getSpellData(4), true) / 2;
                JsonNode attackData = parentExt.getAttackData(avatar, "spell4");

                Runnable damageActor =
                        () -> {
                            target.addToDamageQueue(
                                    FlamePrincess.this, passiveDamage, attackData, true);
                            ExtensionCommands.createActorFX(
                                    parentExt,
                                    room,
                                    target.getId(),
                                    "_playerGotHitSparks",
                                    500,
                                    target.getId() + "_hit" + Math.random(),
                                    true,
                                    "",
                                    true,
                                    false,
                                    target.getTeam());
                        };

                for (int i = 0; i < 6; i++) {
                    int delay = (i * 500) + 500;
                    scheduleTask(damageActor, delay);
                }
            }
            if (FlamePrincess.this.passiveEnabled
                    && (target.getActorType() == ActorType.BASE
                            || target.getActorType() == ActorType.TOWER)) {
                FlamePrincess.this.passiveEnabled = false;
                ExtensionCommands.removeFx(parentExt, room, id + "_flame_passive");
                ExtensionCommands.actorAbilityResponse(
                        parentExt, player, "passive", true, PASSIVE_COOLDOWN, 0);
                lastPassiveUsage = System.currentTimeMillis();
            }
        }
    }
}
