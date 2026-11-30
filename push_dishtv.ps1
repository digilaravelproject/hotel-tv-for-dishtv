param(
    [string]$CommitMessage = ""
)

Write-Host "=======================================================" -ForegroundColor Cyan
Write-Host "   Pushing to DishTV Repositories (Dual Push Setup)    " -ForegroundColor Cyan
Write-Host "=======================================================" -ForegroundColor Cyan

# 1. Commit if message provided
if ($CommitMessage -ne "") {
    Write-Host "[1/3] Adding changes and committing: '$CommitMessage'" -ForegroundColor Yellow
    git add -A
    git commit -m $CommitMessage
} else {
    Write-Host "[1/3] Checking working tree..." -ForegroundColor Yellow
}

# 2. Push to New DishTV Repo (Main branch)
Write-Host "`n[2/3] Pushing to https://github.com/digilaravelproject/hotel-tv-for-dishtv (branch: main)..." -ForegroundColor Yellow
git push dishtv for-dishtv:main
if ($LASTEXITCODE -ne 0) {
    Write-Host "[ERROR] Failed to push to hotel-tv-for-dishtv! Aborting push to origin." -ForegroundColor Red
    exit $LASTEXITCODE
}
Write-Host "[SUCCESS] Pushed to hotel-tv-for-dishtv (main) successfully!" -ForegroundColor Green

# 3. Push to Existing Hotel TV App Repo (for-dishtv branch)
Write-Host "`n[3/3] Pushing to https://github.com/digilaravelproject/Hotel_TV_App (branch: for-dishtv)..." -ForegroundColor Yellow
git push origin for-dishtv:for-dishtv
if ($LASTEXITCODE -ne 0) {
    Write-Host "[ERROR] Failed to push to Hotel_TV_App (for-dishtv)!" -ForegroundColor Red
    exit $LASTEXITCODE
}
Write-Host "[SUCCESS] Pushed to Hotel_TV_App (for-dishtv) successfully!" -ForegroundColor Green

Write-Host "`n=======================================================" -ForegroundColor Cyan
Write-Host " ALL PUSHES COMPLETED SUCCESSFULLY!" -ForegroundColor Green
Write-Host " 1. hotel-tv-for-dishtv -> main [DONE]" -ForegroundColor Green
Write-Host " 2. Hotel_TV_App        -> for-dishtv [DONE]" -ForegroundColor Green
Write-Host "=======================================================" -ForegroundColor Cyan
