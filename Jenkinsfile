pipeline {
    agent any
    tools {
        maven 'maven'
    }
    parameters {
        // Список допустимых окружений. Jenkins показывает его выпадающим списком в "Build with Parameters".
        choice(
            name: 'APP_ENV',
            choices: ['dev', 'test'],
            description: 'Application environment: selects config/<APP_ENV>.properties'
        )
    }
    environment {
        // Путь к выбранной конфигурации. ApplicationConfig читает переменную окружения APP_CONFIG.
        APP_CONFIG = "config/${params.APP_ENV}.properties"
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
        stage('Package') {
            steps {
                // Библиотеки копируются в target\dependency, чтобы собранный JAR можно было запустить.
                bat 'mvn package -DskipTests dependency:copy-dependencies'
            }
        }
        stage('Config Check') {
            steps {
                // Секрет (фиктивный ключ отмены заказа) берётся из Jenkins Credentials типа "Secret text"
                // с ID order-cancel-key и доступен как переменная APP_CANCEL_KEY только внутри этого блока.
                // Команда в одинарных кавычках: Groovy не подставляет секрет в строку, его читает сам процесс java.
                withCredentials([string(credentialsId: 'order-cancel-key', variable: 'APP_CANCEL_KEY')]) {
                    // Собранный JAR загружает конфигурацию из APP_CONFIG и ключ из APP_CANCEL_KEY и проверяет их.
                    // При ошибке java завершается с кодом 1 и Pipeline падает.
                    bat 'java -cp "target\\laba2-1.0-SNAPSHOT.jar;target\\dependency\\*" config.ConfigCheck --require-cancel-key'
                }
            }
        }
    }
}
