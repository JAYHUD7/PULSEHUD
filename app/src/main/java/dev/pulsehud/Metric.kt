package dev.pulsehud

/** Everything the pill can show besides FPS. Order here = order on the pill and in settings. */
enum class Metric(val key: String, val title: String, val sub: String, val default: Boolean, val group: Group) {
    FRAME_TIME("ft", "Frame time", "Average milliseconds per frame", true, Group.FRAME),
    CPU_LOAD("cpu", "CPU load", "Total CPU usage", false, Group.CPU),
    CPU_CLOCK("cpuclk", "CPU clock", "Fastest core's current speed", false, Group.CPU),
    CPU_TEMP("cputemp", "CPU temp", "Average of all CPU sensors", false, Group.CPU),
    GPU_LOAD("gpu", "GPU load", "How busy the GPU is", false, Group.GPU),
    GPU_CLOCK("gpuclk", "GPU clock", "Current GPU speed", false, Group.GPU),
    GPU_TEMP("gputemp", "GPU temp", "Average of all GPU sensors", false, Group.GPU),
    RAM("ram", "RAM", "Memory in use", false, Group.RAM),
    BATTERY("bat", "Battery level", "Charge remaining", false, Group.BAT),
    POWER("watts", "Power draw", "Watts going in or out of the battery", false, Group.BAT),
    BATT_TEMP("battemp", "Battery temp", "Battery temperature", false, Group.BAT),
    CLOCK("clock", "Time", "Current time, handy in fullscreen games", false, Group.CLOCK);

    enum class Group { FRAME, CPU, GPU, RAM, BAT, CLOCK }
}

/** One reading of the enabled metrics; null = unavailable or not requested. */
data class Stats(
    val cpuLoad: Int? = null,
    val cpuMhz: Int? = null,
    val cpuTemp: Float? = null,
    val gpuLoad: Int? = null,
    val gpuMhz: Int? = null,
    val gpuTemp: Float? = null,
    val ramUsedGb: Float? = null,
    val batteryPct: Int? = null,
    val watts: Float? = null,
    val battTemp: Float? = null,
)
