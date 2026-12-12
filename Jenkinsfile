pipeline {
    agent any
    tools {
        maven 'Maven'
    }
    triggers {
        // Polling works with a local Jenkins even without a public webhook.
        pollSCM('H/2 * * * *')
    }
    options {
        skipDefaultCheckout(true)
        disableConcurrentBuilds()
        timestamps()
    }
    environment {
        // Replace with your Docker Hub username.
        DOCKER_REPO = 'YOUR_DOCKERHUB_USERNAME/expense-tracker'
        APP_NAME = 'expense-tracker'
        SMOKE_NAME = 'expense-tracker-smoke'
    }
    stages {
        stage('Checkout') {
            steps { checkout scm }
        }
        stage('Maven Build and Tests') {
            steps { bat 'mvn -B clean package' }
            post {
                always { junit testResults: 'target/surefire-reports/*.xml', allowEmptyResults: true }
                success { archiveArtifacts artifacts: 'target/expense-tracker.jar', fingerprint: true }
            }
        }
        stage('Docker Image Build') {
            steps { bat 'docker build -t %DOCKER_REPO%:%BUILD_NUMBER% .' }
        }
        stage('Container Smoke Test') {
            steps {
                bat '''
                    @echo off
                    docker rm -f %SMOKE_NAME% >nul 2>&1
                    docker run -d --name %SMOKE_NAME% %DOCKER_REPO%:%BUILD_NUMBER%
                    if errorlevel 1 exit /b 1
                    powershell -NoProfile -Command "$ok=$false; for($i=0;$i -lt 15;$i++){ docker exec $env:SMOKE_NAME java -jar /app/app.jar --healthcheck; if($LASTEXITCODE -eq 0){$ok=$true;break}; Start-Sleep -Seconds 2 }; if(-not $ok){exit 1}"
                    if errorlevel 1 exit /b 1
                '''
            }
            post { always { bat 'docker rm -f %SMOKE_NAME% >nul 2>&1 || exit /b 0' } }
        }
        stage('Tag and Push to Docker Hub') {
            steps {
                withCredentials([usernamePassword(credentialsId: 'dockerhub-credentials',
                    usernameVariable: 'DOCKER_USERNAME', passwordVariable: 'DOCKER_PASSWORD')]) {
                    bat '''
                        @echo off
                        docker tag %DOCKER_REPO%:%BUILD_NUMBER% %DOCKER_REPO%:latest
                        if errorlevel 1 exit /b 1
                        powershell -NoProfile -NonInteractive -Command "$env:DOCKER_PASSWORD | docker login --username $env:DOCKER_USERNAME --password-stdin; exit $LASTEXITCODE"
                        if errorlevel 1 exit /b 1
                        docker push %DOCKER_REPO%:%BUILD_NUMBER%
                        if errorlevel 1 exit /b 1
                        docker push %DOCKER_REPO%:latest
                        if errorlevel 1 exit /b 1
                    '''
                }
            }
            post { always { bat 'docker logout' } }
        }
        stage('Deploy') {
            steps {
                bat '''
                    @echo off
                    docker rm -f %APP_NAME% >nul 2>&1
                    docker run -d --name %APP_NAME% --restart unless-stopped -p 127.0.0.1:8083:8080 -v expense-data:/app/data %DOCKER_REPO%:%BUILD_NUMBER%
                    if errorlevel 1 exit /b 1
                '''
            }
        }
        stage('Monitor and Verify') {
            steps {
                bat '''
                    @echo off
                    powershell -NoProfile -Command "$ok=$false; for($i=0;$i -lt 20;$i++){ try { if((Invoke-WebRequest -UseBasicParsing http://127.0.0.1:8083/health -TimeoutSec 3).StatusCode -eq 200){$ok=$true;break} } catch {}; Start-Sleep -Seconds 2 }; if(-not $ok){exit 1}"
                    if errorlevel 1 exit /b 1
                    docker ps --filter name=%APP_NAME%
                    docker logs --tail 20 %APP_NAME%
                '''
            }
        }
    }
}
