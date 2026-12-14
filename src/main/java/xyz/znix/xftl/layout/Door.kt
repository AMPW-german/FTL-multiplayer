package xyz.znix.xftl.layout

import org.jdom2.Element
import xyz.znix.xftl.Constants
import xyz.znix.xftl.Constants.ROOM_SIZE
import xyz.znix.xftl.Ship
import xyz.znix.xftl.crew.AbstractCrew
import xyz.znix.xftl.f
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.math.Direction
import xyz.znix.xftl.math.IPoint
import xyz.znix.xftl.math.RoomPoint
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.rendering.Image
import xyz.znix.xftl.savegame.SaveUtil
import kotlin.math.abs
import kotlin.math.max

data class Door(val position: ConstPoint, val left: Room?, val right: Room?, val isVertical: Boolean) {
    init {
        check(left != null || right != null) { "Cannot have a door detached from any room" }
    }

    val ship: Ship = left?.ship ?: right!!.ship

    /**
     * The doors that are one wide door with this one (see
     * tools/wide_passages.py and doc/game/drone-sizes.md): the doors side by
     * side on 2 or 3 cells of a wall, from the first (this one, for a
     * single door). They open and close as one, are broken down as one (the
     * first keeping its damage), and the first draws them, as one door as
     * long as they are.
     */
    var group: List<Door> = listOf(this)
        internal set

    // The wide door's first door, which keeps its state and draws it
    private val leader: Door get() = group[0]

    // Offset of this room from the ship's 0,0 screen position
    val offsetX get() = ROOM_SIZE * (position.x + ship.offset.x)
    val offsetY get() = ROOM_SIZE * (position.y + ship.offset.y)

    val pixelCentre: ConstPoint by lazy {
        if (isVertical) {
            ConstPoint(offsetX, offsetY + ROOM_SIZE / 2)
        } else {
            ConstPoint(offsetX + ROOM_SIZE / 2, offsetY)
        }
    }

    val leftPos: RoomPoint? = if (left == null) null else RoomPoint(left, position - left.position + offsetFor(left))
    val rightPos: RoomPoint? =
        if (right == null) null else RoomPoint(right, position - right.position + offsetFor(right))

    val isAirlock: Boolean get() = left == null || right == null

    /**
     * True while a room on either side is locked down (see
     * [Room.lockdownTime]): crystal seals the door, so it's shut, and no
     * one gets through it: crew (the ship's own too) sent through it stop
     * and shoot at it, but can't break it down.
     */
    val isSealed: Boolean get() = left?.isLockedDown == true || right?.isLockedDown == true

    val maxHealth: Int
        get() {
            // The number of attacks required to break a level 2/3/4 door
            val healths = ship.sys.difficulty.doorHealths

            if (isHacked) {
                return healths[2] // Level 3 equivalent
            }

            val baseLevel = ship.doorsSystem?.effectivePower ?: 0
            if (baseLevel < 2) {
                // Low-level doors have four health for whatever reason,
                // but don't actually stop boarders.
                return 4
            }

            return healths[baseLevel - 2]
        }

    /**
     * True if this door is considered to be open for the purposes
     * of letting air and/or intruders through.
     *
     * The door will animate open when a friendly crewmember is walking
     * through, but that won't let intruders or air through.
     */
    var open: Boolean
        // A lockdown's crystal holds it shut (see isSealed)
        get() = isSetOpen && !isSealed
        set(value) {
            for (door in group)
                door.isSetOpen = door.isBroken || value
        }

    /**
     * Whether the door's been opened, whether or not a lockdown's holding
     * it shut (see [open]): it opens again once the lockdown's lifted.
     */
    var isSetOpen: Boolean = false
        private set

    /**
     * The amount of damage this door has taken. Once this is equal to
     * [maxHealth], the door is stuck open for a few seconds.
     *
     * Storing damage is better than storing health, because if the doors
     * are upgraded or damaged then the change applies to the doors
     * immediately, rather than when the door health is next reset.
     */
    var damage: Int = 0
        private set

    // When a door is broken by intruders, it's locked open for a few seconds.
    // This tracks how much longer that is.
    private var brokenOpenTimer: Float? = null

    val isBroken: Boolean get() = leader.brokenOpenTimer != null

    // True if the player is hovering over this door
    private var hovered: Boolean = false

    /** Whether the mouse is over this door, and the player can open or close it. */
    val isHovered: Boolean get() = hovered

    // Set during the update cycle by crew walking through this door.
    // This is how we know if a door should appear to open for
    // a crewmember or not.
    private var crewOpenDemand: Boolean = false

    // How open this door is. This is updated to produce the animation.
    private var stateAnimation: Float = 0f

    /**
     * True if this door is controlled by a hacking system, either by hacking
     * one of the adjacent rooms or by actively hacking the door system.
     */
    var isHacked = false
        private set

    /**
     * The level of this door.
     */
    val level: Int
        get() {
            when {
                isHacked -> return 5
                else -> return ship.doorsSystem?.effectivePower ?: 0
            }
        }

    /**
     * The other room this door connects to
     */
    fun other(room: Room): Room? {
        return when (room) {
            left -> right
            right -> left
            else -> throw IllegalArgumentException("Supplied room '$room' is not part of the door")
        }
    }

    /**
     * The position (relative to the given room) for one side of the door
     */
    fun roomPos(room: Room): RoomPoint {
        return when (room) {
            left -> leftPos!!
            right -> rightPos!!
            else -> throw IllegalArgumentException("Supplied room '$room' is not part of the door")
        }
    }

    /**
     * The position of the other side of the door, relative to the other room
     *
     * This is essentially roomPos(other(room)) but with null handling
     */
    fun otherPos(room: Room): IPoint? {
        return roomPos(other(room) ?: return null)
    }

    private fun offsetFor(room: Room): ConstPoint {
        return if (isVertical)
            if (room.x == position.x) ConstPoint.ZERO else ConstPoint(-1, 0)
        else
            if (room.y == position.y) ConstPoint.ZERO else ConstPoint(0, -1)
    }

    /**
     * Find the direction you would have to walk to go through this door, if standing inside [room].
     */
    fun dirFor(room: Room): Direction {
        return if (isVertical)
            if (room.x == position.x) Direction.LEFT else Direction.RIGHT
        else
            if (room.y == position.y) Direction.UP else Direction.DOWN
    }

    /**
     * Called by crewmembers walking through this door to request that it opens visually.
     */
    fun crewRequestOpen(crew: AbstractCrew) {
        // We're obviously not going to open the door for boarders, nor
        // through a lockdown's crystal
        if (isLockedFor(crew) || isSealed)
            return

        crewOpenDemand = true
    }

    /** Whether any door in this group is opening for a crewmember this tick. */
    val coopCrewOpenDemand: Boolean get() = group.any { it.crewOpenDemand }

    fun clearCoopProjectionOpenDemand() {
        crewOpenDemand = false
    }

    /** Install the server-authoritative hacking effect in a co-op projection ship. */
    fun updateCoopProjectionHackState() {
        updateHackState()
    }

    private fun updateHackState() {
        isHacked = ship.doorsSystem?.isHackActive == true ||
                left?.system?.isHackedPoweredUp == true ||
                right?.system?.isHackedPoweredUp == true
    }

    fun update(dt: Float) {
        // If a crewmember is walking through this door, they'll
        // set crewOpenDemand every update.
        crewOpenDemand = false

        // If this is an airlock, instantly drain the air from this room.
        // Air transfer between non-airlock doors is handled by OxygenTransfer
        if (open && (left == null || right == null)) {
            // If the door has only just opened, and we have more than 10% oxygen
            // (a number pulled from vanilla) then play the whoosh sound.
            val maxOxygen = max(left?.oxygen ?: 0f, right?.oxygen ?: 0f)
            if (maxOxygen > 0.1f) {
                ship.airLossSound.play()
            }

            left?.oxygen = 0f
            right?.oxygen = 0f
        }

        attackFlash = (attackFlash - dt).coerceAtLeast(0f)

        // Run the timer for doors that were broken open.
        if (brokenOpenTimer != null) {
            val newTime = brokenOpenTimer!! - dt
            if (newTime <= 0f) {
                brokenOpenTimer = null
            } else {
                brokenOpenTimer = newTime
            }
        } else if (isHacked) {
            // Hacked doors automatically shut themselves
            open = false
        } else if (ship.doorsSystem?.broken == true) {
            // With the doors system destroyed, the doors can't be held open
            // either (they still let the crew through), so the airlocks
            // close, and the doors system's room gets its air back to be
            // repaired
            open = false
        }

        // The door counts as hacked if the system on either side of it is hacked
        // and the hacking system is at least powered on, or (for any door) if
        // the doors system is hacked with a hacking pulse.
        updateHackState()
    }

    /**
     * Whether the player can open and close this door: not while it's
     * broken or hacked, nor while the ship's doors system is destroyed or
     * ionised down to no power (when the doors are drawn red, see [level]).
     * They stay as they were while it's ionised.
     */
    val isControllable: Boolean
        get() = !isBroken && !isHacked && !isSealed && ship.doorsSystem.let { it == null || (!it.broken && it.effectivePower > 0) }

    fun clearMouseHover() {
        hovered = false
    }

    fun updateMouseHover(x: Int, y: Int) {
        // Broken and hacked doors can't be controlled by the player.
        if (!isControllable) {
            hovered = false
            return
        }

        var centreX = offsetX
        var centreY = offsetY

        if (isVertical) {
            centreY += ROOM_SIZE / 2
        } else {
            centreX += ROOM_SIZE / 2
        }

        hovered = false

        val hoverRange = 10

        if (x !in centreX - hoverRange..centreX + hoverRange)
            return
        if (y !in centreY - hoverRange..centreY + hoverRange)
            return

        hovered = true
    }

    fun click(x: Int, y: Int): Boolean {
        if (!isUnderMouse(x, y))
            return false

        toggle()
        return true
    }

    /**
     * Whether the mouse at ([x], [y]) (relative to the ship) is over this
     * door, and the player can open or close it.
     */
    fun isUnderMouse(x: Int, y: Int): Boolean {
        // Update our hovered status, since we use that
        // to determine if we're being clicked.
        updateMouseHover(x, y)
        return hovered
    }

    fun toggle() {
        if (isControllable)
            open = !open
    }

    fun render(g: Graphics, alpha: Float) {
        // A wide door's drawn by its first door, the whole of it
        if (leader !== this)
            return
        val size = group.size

        val animationDir = when {
            open || group.any { it.crewOpenDemand } -> 1
            else -> -1
        }

        // The player's doors make a sound as they start to open (for the
        // player, or a crewmember walking through) or close, as in vanilla
        val game = ship.sys
        if (ship.isPlayerShip && !game.isMenuScene && game.renderingDeltaTime > 0f) {
            if (animationDir == 1 && stateAnimation == 0f)
                game.sounds.getSample("doorOpen").play()
            else if (animationDir == -1 && stateAnimation == 1f)
                game.sounds.getSample("doorClose").play()
        }

        stateAnimation = (stateAnimation + animationDir * ship.sys.renderingDeltaTime / ANIMATION_TIME).coerceIn(0f..1f)

        val doorSheet = ship.sys.getImg(if (size == 1) "img/effects/door_sheet.png" else "img/effects/xftl_door_sheet_x$size.png")
        val highlight = ship.sys.getImg(if (size == 1) "img/effects/door_highlight.png" else "img/effects/xftl_door_highlight_x$size.png")

        // Broken and level 1 doors use the same sprite, but broken doors
        // have a colour filter applied to them.
        val sheetY = ROOM_SIZE * size * (level - 1).coerceAtLeast(0)

        // This is used to animate the door opening and closing, selecting the
        // correct frame for its motion.
        val sheetX = ROOM_SIZE * (stateAnimation * 4).toInt()

        val filter = if (level == 0) Constants.DOOR_BROKEN_FILTER else Colour.white

        // Note that isVertical refers to whether the door is vertical
        // or not, NOT whether the two rooms it joins are placed one
        // above the other.
        // (a wide door's sprite is as long as its cells, upright, turned
        // round its far end for a horizontal one)
        val length = ROOM_SIZE * size
        g.pushTransform()
        if (isVertical) {
            g.translate(offsetX.f - ROOM_SIZE / 2, offsetY.f)
        } else {
            g.translate(offsetX.f + length, offsetY.f - ROOM_SIZE / 2)
            g.rotate(0f, 0f, 90f)
        }

        // Draw the mouse hover highlight
        val frame = (stateAnimation * 4).toInt()
        if (group.any { it.hovered }) {
            val highlightFilter = Colour(1f, 1f, 1f, 0.75f)
            drawHighlight(highlight, frame, highlightFilter)
        }

        // Flash red when it's hit by boarders, so it's clear which door
        // they're breaking down
        if (attackFlash > 0f) {
            drawHighlight(highlight, frame, Colour(1f, 0.2f, 0.2f, attackFlash / ATTACK_FLASH_TIME))
        }

        doorSheet.draw(
            0f, 0f, ROOM_SIZE.f, length.f,

            sheetX.f, sheetY.f,
            sheetX.f + ROOM_SIZE, sheetY.f + length,
            alpha, filter
        )

        // (A sealed door's covered in the lockdown's crystal, see
        // Room.renderLockdown)

        g.popTransform()
    }

    /**
     * Draw the highlight around the door (in its sprite's space), as it is
     * at the animation's [frame]: around its two halves as they slide
     * apart, not filling the gap between them.
     */
    private fun drawHighlight(highlight: Image, frame: Int, filter: Colour) {
        // A wide door's highlights are made for each frame (see
        // tools/door_sizes.py)
        if (group.size > 1) {
            val length = (ROOM_SIZE * group.size).f
            val x = (ROOM_SIZE * frame).f
            highlight.draw(0f, 0f, ROOM_SIZE.f, length, x, 0f, x + ROOM_SIZE, length, 1f, filter)
            return
        }
        if (frame == 0) {
            highlight.draw(0f, 0f, filter)
            return
        }

        // Where the halves' inner ends are in this frame, and the
        // highlight's margin around them
        val topEnd = (HALVES_CLOSED_AT - HALVES_STEP * frame + HIGHLIGHT_MARGIN + 1).f
        val bottomStart = (HALVES_CLOSED_AT + HALVES_STEP * frame - HIGHLIGHT_MARGIN).f
        val size = ROOM_SIZE.f
        highlight.draw(0f, 0f, size, topEnd, 0f, 0f, size, topEnd, 1f, filter)
        highlight.draw(0f, bottomStart, size, size, 0f, bottomStart, size, size, 1f, filter)
    }

    // How long the red flash after a hit has left (see attackDoor)
    private var attackFlash = 0f

    fun attackDoor() {
        // (a wide door's one door, its first keeping its damage)
        if (leader !== this) {
            leader.attackDoor()
            return
        }
        if (isSealed)
            return

        damage++
        attackFlash = ATTACK_FLASH_TIME

        // When we're broken, start a timer that keeps the doors
        // open until it's elapsed.
        if (damage >= maxHealth) {
            open = true
            damage = 0
            brokenOpenTimer = 7f
        }
    }

    fun resetHealth() {
        damage = 0
    }

    fun saveToXML(): Element? {
        // Currently we have nothing to serialise. Returning null means there
        // isn't a blank element in the savefile.
        // Note that whether the door is open or closed is serialised separately.

        if (damage == 0 && brokenOpenTimer == null) {
            return null
        }

        val elem = Element("door")

        SaveUtil.addAttrInt(elem, "damage", damage)
        SaveUtil.addAttrFloat(elem, "brokenOpen", brokenOpenTimer)

        return elem
    }

    fun loadFromXML(elem: Element) {
        damage = SaveUtil.getAttrInt(elem, "damage")
        brokenOpenTimer = SaveUtil.getAttrFloatOrNull(elem, "brokenOpen")
    }

    // Called if we returned null from saveToXML.
    fun loadWithoutXML() {
        damage = 0
        brokenOpenTimer = null
    }

    fun loadSavedOpen(open: Boolean) {
        // Called when this door's open/closed state is loaded.
        this.open = open

        // Skip the animation when the door is first opened.
        // Note the crew gets a few updates before this is called, so crew
        // requests will be handled properly.
        val visualOpen = open || group.any { it.crewOpenDemand }
        leader.stateAnimation = if (visualOpen) 1f else 0f
    }

    /**
     * Check if a player is walking through this door, based on their
     * top-left position.
     */
    fun checkPlayerPos(room: Room, pos: IPoint): Boolean {
        val x = pos.x
        val y = pos.y

        // We define the doorway as being the 35-pixel-wide box centred
        // on the door. This means we can walk with the edge of our sprite's
        // frame overhanging the room, but it shouldn't be an issue since
        // the sprites certainly aren't drawn all the way up to their edges.

        // Find the position of the cell we neighbour in the player's room.
        val posInRoom = roomPos(room)
        val ourX = posInRoom.offsetX
        val ourY = posInRoom.offsetY

        // The player must be reasonably well aligned, noting that the players
        // are displaced upto eight pixels when shooting at the door.
        if (isVertical && abs(y - ourY) > 8) {
            return false
        }
        if (!isVertical && abs(x - ourX) > 8) {
            return false
        }

        // Check if the player isn't within the rooms bounds, which implies
        // they're walking through the doorway.
        val pxInRoomX = x - room.offsetX
        val pxInRoomY = y - room.offsetY

        return when (isVertical) {
            true -> pxInRoomX !in 0..room.pixelWidth - ROOM_SIZE
            false -> pxInRoomY !in 0..room.pixelHeight - ROOM_SIZE
        }
    }

    /**
     * Check if a given position matches either of the cells we connect.
     */
    fun hasRoomPos(point: RoomPoint): Boolean {
        return point == leftPos || point == rightPos
    }

    /**
     * Check if the given crewmember is prevented from walking through the
     * door because it's locked closed.
     */
    fun isLockedFor(crew: AbstractCrew): Boolean {
        // Crystal's sealed it, against everyone: they stop at it and shoot
        // at it, though they can't break it (see attackDoor)
        if (isSealed) {
            return true
        }

        if (open) {
            return false
        }

        if (isHacked) {
            return crew.mode == AbstractCrew.SlotType.CREW
        }

        // If there isn't a doors system, the door isn't locked.
        val baseLevel = ship.doorsSystem?.effectivePower ?: 0
        if (baseLevel < 2) {
            return false
        }

        return crew.mode == AbstractCrew.SlotType.INTRUDER
    }

    companion object {
        private const val ANIMATION_TIME: Float = 0.2f

        // How long a door flashes red after boarders hit it
        private const val ATTACK_FLASH_TIME: Float = 0.5f

        // Vanilla's door_sheet.png (see drawHighlight): its halves meet at
        // this row, and each frame of opening moves them apart by
        // HALVES_STEP rows; door_highlight.png's cut a row past their inner
        // ends, so a gap opens between them
        private const val HALVES_CLOSED_AT = 17
        private const val HALVES_STEP = 2
        private const val HIGHLIGHT_MARGIN = 1
    }
}
