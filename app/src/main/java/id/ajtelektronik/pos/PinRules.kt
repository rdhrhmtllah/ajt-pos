package id.ajtelektronik.pos

fun validExistingPin(pin: String): Boolean = (pin.length == 4 || pin.length in 6..12) && pin.all { it in '0'..'9' }

fun requireNewPin(pin: String) {
    require(pin.length in 6..12 && validExistingPin(pin)) { "PIN baru harus terdiri dari 6–12 angka." }
    require(pin.toSet().size > 1 && !"01234567890123456789".contains(pin) &&
        !"98765432109876543210".contains(pin)) { "Hindari PIN berulang atau berurutan." }
}

private fun penalty(failures: Int) = if (failures < 5) 0L else 30_000L shl (failures.coerceAtMost(10) - 5)
private const val TIME_MASK = (1L shl 40) - 1

fun pinDeadline(failures: Int, boot: Int, elapsed: Long): Long {
    val wait = penalty(failures)
    if (wait == 0L) return 0
    return -(((boot.toLong() and 0x7fffff) shl 40) or ((elapsed + wait) and TIME_MASK))
}

fun pinWaitMillis(failures: Int, deadline: Long, boot: Int, elapsed: Long, wall: Long): Long {
    if (deadline == 0L) return 0
    if (deadline > 0) return (deadline - wall).coerceIn(0L, penalty(failures))
    val packed = -deadline
    val finish = if ((packed ushr 40) == (boot.toLong() and 0x7fffff)) packed and TIME_MASK else penalty(failures)
    return (finish - elapsed).coerceIn(0L, penalty(failures))
}

