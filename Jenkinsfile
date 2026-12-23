def rollbackAndFail(String reason) {
    def rc = bat(script: 'deploy\\rollback.cmd', returnStatus: true)
    if (rc == 3) {
        error("${reason}. The deployment directory was not changed.")
    }
    if (rc == 4) {
        error("${reason}. Rollback impossible: this was the first deployment, there is no previous version.")
    }
    if (rc != 0) {
        error("${reason}. Rollback FAILED, check ${env.DEPLOY_DIR} manually.")
    }
    echo 'Checking the restored version...'
    def restored = 1
    withCredentials([string(credentialsId: 'order-cancel-key', variable: 'APP_CANCEL_KEY')]) {
        restored = bat(script: 'deploy\\verify.cmd', returnStatus: true)
    }
    error("${reason}. Previous version restored; restored version check: ${restored == 0 ? 'PASSED' : 'FAILED'}.")
}

pipeline {
    agent any
    options {
        disableConcurrentBuilds()
    }
    tools {
        maven 'maven'
    }
    parameters {
        choice(
            name: 'APP_ENV',
            choices: ['dev', 'test'],
            description: 'Application environment: selects config/<APP_ENV>.properties'
        )
    }
    environment {
        APP_CONFIG = "config/${params.APP_ENV}.properties"
        DEPLOY_DIR = 'C:\\JenkinsDeploy\\laba2'
        JAVA_TOOL_OPTIONS = '-Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8'
    }
    stages {
        stage('Checkout') {
            steps {
                checkout scm
            }
        }
        stage('Validate Environment') {
            steps {
                script {
                    def allowed = ['dev', 'test']
                    if (!allowed.contains(params.APP_ENV)) {
                        error("Unsupported APP_ENV '${params.APP_ENV}'. Allowed values: ${allowed.join(', ')}")
                    }
                    if (!fileExists(env.APP_CONFIG)) {
                        error("Configuration file ${env.APP_CONFIG} not found in the repository")
                    }
                    currentBuild.displayName = "#${env.BUILD_NUMBER} ${params.APP_ENV}"
                    echo "Selected environment: ${params.APP_ENV}, configuration file: ${env.APP_CONFIG}"
                }
            }
        }
        stage('Build') {
            steps {
                bat 'mvn clean compile'
            }
        }
        stage('Static Analysis') {
            steps {
                bat 'mvn checkstyle:check'
            }
        }
        stage('Test') {
            steps {
                bat 'mvn test'
            }
        }
        stage('Reliability Testing') {
            steps {
                echo 'Running reliability tests: negative inputs, boundary values, failure simulation...'
                bat 'mvn test -Preliability'
            }
        }
        stage('Package') {
            steps {
                bat "mvn package -DskipTests -Dbuild.commit=${env.GIT_COMMIT ?: 'unknown'}"
            }
        }
        stage('Deploy') {
            steps {
                script {
                    try {
                        bat 'deploy\\deploy.cmd'
                    } catch (err) {
                        rollbackAndFail('Deploy failed')
                    }
                }
            }
        }
        stage('Run and Verify') {
            steps {
                script {
                    try {
                        withCredentials([string(credentialsId: 'order-cancel-key', variable: 'APP_CANCEL_KEY')]) {
                            bat 'deploy\\verify.cmd'
                        }
                    } catch (err) {
                        rollbackAndFail("Run and Verify failed for environment ${params.APP_ENV}")
                    }
                }
            }
        }
    }
}
