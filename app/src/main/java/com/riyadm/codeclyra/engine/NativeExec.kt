package com.riyadm.codeclyra.engine

/** JNI surface of cpp/spawn.c. */
internal object NativeExec {
    init {
        System.loadLibrary("clyra")
    }

    /** Returns the child's pid, or a negative errno. [pipes] receives the read ends of stdout and stderr. */
    @JvmStatic
    external fun spawn(argv: Array<ByteArray>, env: Array<ByteArray>, keepFds: IntArray, pipes: IntArray, niceness: Int): Int

    @JvmStatic
    external fun waitFor(pid: Int): Int

    @JvmStatic
    external fun signal(pid: Int, sig: Int): Int

    const val SIGINT = 2
    const val SIGKILL = 9
    const val SIGCONT = 18
    const val SIGSTOP = 19
}
