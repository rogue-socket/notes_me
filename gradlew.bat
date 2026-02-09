@echo off
setlocal enabledelayedexpansion
set script_dir=%~dp0
set gradle_jar=%script_dir%gradle\wrapper\gradle-wrapper.jar
if defined JAVA_HOME (
    set java_exe=%JAVA_HOME%\bin\java.exe
) else (
    set java_exe=java
)
"%java_exe%" -cp "%gradle_jar%" org.gradle.wrapper.GradleWrapperMain %*
