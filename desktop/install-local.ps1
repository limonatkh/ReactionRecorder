# بيبني البرنامج (createDistributable)، بينسخه لـ %USERPROFILE%\ReactionRecorderControl، وبيعمل اختصار على سطح المكتب.
# شغّله بعد كل تعديل عشان الاختصار يفتح آخر نسخة.
$ErrorActionPreference = 'Stop'
if (-not $env:JAVA_HOME) { $env:JAVA_HOME = 'C:\Program Files\Microsoft\jdk-17.0.21.102-hotspot' }
# jpackage بيخرب مع إعدادات ويندوز العربية؛ و IPv4 عشان Gradle يقدر يشتغل على هاللابتوب
$env:JAVA_TOOL_OPTIONS = '-Duser.language=en -Duser.country=US -Duser.region=US -Dfile.encoding=UTF-8 -Djava.net.preferIPv4Stack=true'
Set-Location $PSScriptRoot
$gradle = if (Test-Path 'C:\tools\gradle-8.10.2\bin\gradle.bat') { 'C:\tools\gradle-8.10.2\bin\gradle.bat' } else { '.\gradlew.bat' }
& $gradle createDistributable
if ($LASTEXITCODE -ne 0) { throw 'build failed' }
Get-Process -Name 'ReactionRecorder Control' -ErrorAction SilentlyContinue | Stop-Process -Force -ErrorAction SilentlyContinue
Start-Sleep -Seconds 2
# مش جوا AppData: لو السكربت اشتغل من تطبيق Claude، ويندوز بيحط المجلد بمساحة خاصة والاختصار ما بيلاقيه
$dest = Join-Path $env:USERPROFILE 'ReactionRecorderControl'
$old = Join-Path $env:LOCALAPPDATA 'ReactionRecorderControl'
if (Test-Path $old) { Remove-Item -Recurse -Force $old }
if (Test-Path $dest) { Remove-Item -Recurse -Force $dest }
Copy-Item -Recurse 'build\compose\binaries\main\app\ReactionRecorder Control' $dest
# أداة الفيديو للمونتاج (مش بالمستودع): جنب البرنامج
$ff = @($env:RR_FFMPEG, 'C:\projects\SimulationStudio\vendor\ffmpeg\ffmpeg.exe', (Get-Command ffmpeg -ErrorAction SilentlyContinue).Source) | Where-Object { $_ -and (Test-Path $_) } | Select-Object -First 1
if ($ff) { Copy-Item $ff (Join-Path $dest 'ffmpeg.exe') } else { Write-Warning 'ffmpeg not found: editing on the laptop will not work' }
$exe = Join-Path $dest 'ReactionRecorder Control.exe'
$desk = [Environment]::GetFolderPath('Desktop')
$ws = New-Object -ComObject WScript.Shell
$lnk = $ws.CreateShortcut((Join-Path $desk 'غرفة التحكم - ReactionRecorder.lnk'))
$lnk.TargetPath = $exe
$lnk.WorkingDirectory = $dest
$lnk.IconLocation = "$exe,0"
$lnk.Description = 'ReactionRecorder - غرفة التحكم'
$lnk.Save()
"OK: $exe"
