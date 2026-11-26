# يبني ملف التثبيت (MSI) لبرنامج غرفة التحكم.
# ليش هالسكربت: jpackage فيه خلل مع إعدادات ويندوز العربية (بيكتب أرقام عربية جوا أسماء WiX فبيفشل).
# الحل: نشغّله بلغة إنجليزية. الناتج: build\compose\binaries\main\msi\
$ErrorActionPreference = 'Stop'
if (-not $env:JAVA_HOME) { $env:JAVA_HOME = 'C:\Program Files\Microsoft\jdk-17.0.21.102-hotspot' }
$env:JAVA_TOOL_OPTIONS = '-Duser.language=en -Duser.country=US -Duser.region=US -Dfile.encoding=UTF-8 -Djava.net.preferIPv4Stack=true'
Set-Location $PSScriptRoot
& .\gradlew.bat --stop | Out-Null
& .\gradlew.bat packageMsi
Get-ChildItem build\compose\binaries\main\msi\*.msi | Select-Object Name, Length
