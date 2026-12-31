plugins {
    id("com.android.application") version "8.10.1" apply false
    id("org.jetbrains.kotlin.android") version "2.1.21" apply false
}

// Путь к проекту может быть длинным, а Windows не любит пути длиннее 260 символов,
// поэтому папку сборки можно вынести через переменную NOMUSIC_BUILD_DIR.
System.getenv("NOMUSIC_BUILD_DIR")?.let { dir ->
    allprojects { layout.buildDirectory.set(File(dir, if (path == ":") "root" else name)) }
}
