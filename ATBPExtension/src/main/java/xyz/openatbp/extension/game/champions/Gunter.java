package xyz.openatbp.extension.game.champions;

import java.awt.geom.Line2D;
import java.awt.geom.Point2D;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;

import com.smartfoxserver.v2.entities.User;

import xyz.openatbp.extension.ATBPExtension;
import xyz.openatbp.extension.ExtensionCommands;
import xyz.openatbp.extension.RoomHandler;
import xyz.openatbp.extension.game.*;
import xyz.openatbp.extension.game.actors.Actor;
import xyz.openatbp.extension.game.actors.UserActor;
import xyz.openatbp.extension.pathfinding.PathFinder;

public class Gunter extends UserActor {
    private static final float E_OFFSET_DISTANCE_BOTTOM = 0.5f;
    private static final float E_OFFSET_DISTANCE_TOP = 5f;
    private static final float E_SPELL_RANGE = 8f;
    private static final int E_DURATION = 2500;
    private static final float PASSIVE_RADIUS = 2f;
    private boolean ultActivated = false;
    private long ultStartTime = 0;
    private int qTime;

    AbilityShape eTrapezoid = null;

    public Gunter(User u, ATBPExtension parentExt) {
        super(u, parentExt);
    }

    @Override
    public void update(int msRan) {
        super.update(msRan);
        if (this.ultActivated && this.eTrapezoid != null) {
            JsonNode spellData = parentExt.getAttackData(getAvatar(), "spell3");
            RoomHandler handler = this.parentExt.getRoomHandler(this.room.getName());
            List<Actor> nearbyEnemies =
                    Champion.getEnemyActorsInRadius(handler, team, location, E_SPELL_RANGE + 2);
            if (!nearbyEnemies.isEmpty()) {
                for (Actor a : nearbyEnemies) {
                    if (isNeitherTowerNorAlly(a)
                            && eTrapezoid.contains(a.getLocation(), a.getCollisionRadius())
                            && a.isNotLeaping()) {
                        double damage = getSpellDamage(spellData, false) / 10d;
                        a.addToDamageQueue(this, damage, spellData, true);
                    }
                }
            }
        }
        if (this.ultActivated && this.hasInterrupingCC()) {
            this.interruptE();
            this.eTrapezoid = null;
            this.ultActivated = false;
        }
        if (this.ultActivated
                && System.currentTimeMillis() - ultStartTime >= 2000
                && !hasInterrupingCC()) {
            ExtensionCommands.actorAnimate(parentExt, room, id, "spell3c", 100, false);
        }
        if (this.ultActivated && System.currentTimeMillis() - this.ultStartTime >= E_DURATION) {
            ultActivated = false;
            eTrapezoid = null;
        }
    }

    @Override
    public boolean canUseAbility(int ability) {
        if (ultActivated && ability != 1) return false;
        else return super.canUseAbility(ability);
    }

    @Override
    public boolean canAttack() {
        if (this.ultActivated) return false;
        else return super.canAttack();
    }

    @Override
    public boolean canMove() {
        if (this.ultActivated) return false;
        else return super.canMove();
    }

    @Override
    public void die(Actor a) {
        super.die(a);
        if (this.ultActivated) {
            this.ultActivated = false;
            this.eTrapezoid = null;
            ExtensionCommands.removeFx(this.parentExt, this.room, this.id + "_gunterPower");
            ExtensionCommands.removeFx(this.parentExt, this.room, this.id + "gunterUlt");
            ExtensionCommands.actorAnimate(this.parentExt, this.room, this.id, "run", 500, false);
        }
    }

    @Override
    public void handleKill(Actor a, JsonNode attackData) {
        super.handleKill(a, attackData);
        if (attackData.has("spellName")
                && !attackData.get("spellName").asText().contains("spell_3")) this.shatter(a);
        else if (attackData.has("attackName")
                && attackData.get("attackName").asText().contains("Basic")) this.shatter(a);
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
                if (this.ultActivated) {
                    this.interruptE();
                    this.eTrapezoid = null;
                    this.ultActivated = false;
                }
                this.canCast[0] = false;
                RoomHandler rh = parentExt.getRoomHandler(room.getName());
                PathFinder pf = rh.getPathFinder();

                Point2D dashPoint = pf.getDashPoint(this, new Line2D.Float(location, dest));

                double time = location.distance(dashPoint) / DEFAULT_DASH_SPEED;
                qTime = (int) (time * 1000);

                Runnable onEnd =
                        () -> {
                            if (getHealth() > 0 && !hasDashAttackInterruptCC()) {
                                ExtensionCommands.createActorFX(
                                        parentExt,
                                        room,
                                        id,
                                        "gunter_belly_slide_bottles",
                                        1500,
                                        id + "_slide_bottles",
                                        false,
                                        "",
                                        false,
                                        false,
                                        team);
                                ExtensionCommands.playSound(
                                        parentExt, room, id, "sfx_gunter_slide_shatter", location);
                                ExtensionCommands.actorAnimate(
                                        parentExt, room, id, "spell1c", 500, false);
                                RoomHandler handler = parentExt.getRoomHandler(room.getName());
                                List<Actor> affectedActors =
                                        Champion.getActorsInRadius(handler, location, 2f);
                                for (Actor a : affectedActors) {
                                    if (isNeitherTowerNorAlly(a) && a.isNotLeaping()) {
                                        double dmg = getSpellDamage(spellData, true);
                                        a.addToDamageQueue(Gunter.this, dmg, spellData, false);
                                    }
                                }
                            }
                        };

                DashContext ctx =
                        new DashContext.Builder(location, dashPoint, (float) DEFAULT_DASH_SPEED)
                                .canBeRedirected(true)
                                .triggerEndEffectOnRoot(true)
                                .onInterrupt(this::playInterruptSoundAndIdle)
                                .onEnd(onEnd)
                                .build();
                startDash(ctx);

                ExtensionCommands.playSound(parentExt, room, id, "sfx_gunter_slide", location);

                ExtensionCommands.createActorFX(
                        parentExt,
                        room,
                        this.id,
                        "gunter_slide_trail",
                        qTime,
                        this.id + "_gunterTrail",
                        true,
                        "Bip01",
                        true,
                        false,
                        team);
                ExtensionCommands.createActorFX(
                        parentExt,
                        room,
                        this.id,
                        "gunter_slide_snow",
                        qTime,
                        this.id + "_gunterTrail",
                        true,
                        "Bip01",
                        true,
                        false,
                        team);
                ExtensionCommands.actorAnimate(parentExt, room, id, "spell1b", qTime, false);

                ExtensionCommands.actorAbilityResponse(
                        this.parentExt, player, "q", true, getReducedCooldown(cooldown), gCooldown);
                Runnable enableQCasting = () -> canCast[0] = true;
                int delay = getReducedCooldown(cooldown) - qTime;
                scheduleTask(enableQCasting, delay);

                break;
            case 2:
                this.canCast[1] = false;
                try {
                    stopMoving();
                    if (getHealth() > 0) {
                        playSoundWithChance("vo/vo_gunter_w", 50);
                        Line2D abilityLine = Champion.createLineTowards(this.location, dest, 8f);
                        ExtensionCommands.playSound(
                                this.parentExt, this.room, "", "sfx_gunter_wing_it", this.location);

                        String projectile =
                                avatar.contains("green")
                                        ? "projectile_gunter_skin_green_bottle"
                                        : "projectile_gunter_bottle";
                        this.fireProjectile(
                                new BottleProjectile(
                                        this.parentExt, this, abilityLine, 11f, 0.5f, projectile),
                                this.location,
                                dest,
                                8f);
                    }
                } catch (Exception exception) {
                    logExceptionMessage(avatar, ability);
                    exception.printStackTrace();
                }
                ExtensionCommands.actorAbilityResponse(
                        this.parentExt, player, "w", true, getReducedCooldown(cooldown), gCooldown);
                int delay2 = getReducedCooldown(cooldown);
                scheduleTask(
                        abilityRunnable(ability, spellData, cooldown, gCooldown, dest), delay2);
                break;
            case 3:
                this.canCast[2] = false;
                try {
                    stopMoving();
                    this.ultStartTime = System.currentTimeMillis();
                    this.ultActivated = true;
                    this.eTrapezoid =
                            AbilityShape.createTrapezoid(
                                    location,
                                    dest,
                                    E_SPELL_RANGE,
                                    E_OFFSET_DISTANCE_BOTTOM,
                                    E_OFFSET_DISTANCE_TOP);
                    ExtensionCommands.playSound(
                            parentExt, room, this.id, "sfx_gunter_bottles_ultimate", this.location);
                    ExtensionCommands.actorAnimate(parentExt, room, this.id, "spell3b", 2500, true);
                    ExtensionCommands.createActorFX(
                            parentExt,
                            room,
                            this.id,
                            "gunter_powered_up",
                            E_DURATION,
                            this.id + "_gunterPower",
                            true,
                            "Bip01",
                            true,
                            false,
                            team);
                    ExtensionCommands.createActorFX(
                            parentExt,
                            room,
                            this.id,
                            "gunter_bottle_cone",
                            E_DURATION,
                            this.id + "gunterUlt",
                            true,
                            "Bip01",
                            true,
                            false,
                            team);
                } catch (Exception exception) {
                    logExceptionMessage(avatar, ability);
                    exception.printStackTrace();
                }
                ExtensionCommands.actorAbilityResponse(
                        this.parentExt, player, "e", true, getReducedCooldown(cooldown), gCooldown);
                int delay3 = getReducedCooldown(cooldown);
                scheduleTask(
                        abilityRunnable(ability, spellData, cooldown, gCooldown, dest), delay3);
                break;
        }
    }

    public void shatter(Actor a) {
        ExtensionCommands.playSound(
                parentExt, room, "", "sfx_gunter_slide_shatter", a.getLocation());
        ExtensionCommands.createWorldFX(
                parentExt,
                room,
                id,
                "gunter_belly_slide_bottles",
                a.getId() + "_shattered",
                1000,
                (float) a.getLocation().getX(),
                (float) a.getLocation().getY(),
                false,
                team,
                0f);
        RoomHandler handler = this.parentExt.getRoomHandler(this.room.getName());
        List<Actor> enemyActorsInRadius =
                Champion.getEnemyActorsInRadius(
                        handler, this.team, a.getLocation(), PASSIVE_RADIUS);
        for (Actor actor : enemyActorsInRadius) {
            if (isNeitherTowerNorAlly(actor) && actor.isNotLeaping()) {
                JsonNode spellData = this.parentExt.getAttackData(this.getAvatar(), "spell4");
                double dmg = getSpellDamage(spellData, true);
                actor.addToDamageQueue(this, dmg, spellData, false);
            }
        }
    }

    private void interruptE() {
        ExtensionCommands.removeFx(parentExt, this.room, this.id + "_gunterPower");
        ExtensionCommands.removeFx(parentExt, this.room, this.id + "gunterUlt");
        ExtensionCommands.actorAnimate(parentExt, this.room, this.id, "run", 500, false);
        ExtensionCommands.playSound(
                this.parentExt, this.room, this.id, "sfx_skill_interrupted", this.location);
    }

    private GunterAbilityRunnable abilityRunnable(
            int ability, JsonNode spelldata, int cooldown, int gCooldown, Point2D dest) {
        return new GunterAbilityRunnable(ability, spelldata, cooldown, gCooldown, dest);
    }

    private class GunterAbilityRunnable extends AbilityRunnable {

        public GunterAbilityRunnable(
                int ability, JsonNode spellData, int cooldown, int gCooldown, Point2D dest) {
            super(ability, spellData, cooldown, gCooldown, dest);
        }

        @Override
        protected void spellQ() {}

        @Override
        protected void spellW() {
            canCast[1] = true;
        }

        @Override
        protected void spellE() {
            canCast[2] = true;
        }

        @Override
        protected void spellPassive() {}
    }

    private class BottleProjectile extends Projectile {

        public BottleProjectile(
                ATBPExtension parentExt,
                UserActor owner,
                Line2D path,
                float speed,
                float offsetDistance,
                String id) {
            super(parentExt, owner, path, speed, offsetDistance, offsetDistance, id);
        }

        @Override
        protected void hit(Actor victim) {
            JsonNode spellData = parentExt.getAttackData(getAvatar(), "spell2");
            double dmg = getSpellDamage(spellData, true);
            victim.addToDamageQueue(Gunter.this, dmg, spellData, false);
            ExtensionCommands.playSound(
                    parentExt, room, "", "sfx_gunter_bottle_shatter", this.location);
            ExtensionCommands.createWorldFX(
                    parentExt,
                    room,
                    this.id,
                    "gunter_bottle_shatter",
                    this.id + "_bottleShatter",
                    1000,
                    (float) this.location.getX(),
                    (float) this.location.getY(),
                    false,
                    team,
                    0f);
            destroy();
        }
    }
}
