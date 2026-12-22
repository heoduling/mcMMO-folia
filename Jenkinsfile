pipeline {
	agent any

	tools {
		jdk 'jdk17'
		// If you configured Maven as a Jenkins tool, add:
		// maven 'Maven3'
	}

	options {
		timestamps()
		disableConcurrentBuilds()
	}

	stages {
		stage('Checkout') {
			steps {
				checkout scm
			}
		}

		stage('Build') {
			steps {
				sh 'mvn -V -B -Psql-tests clean package'
			}
		}

        stage('Deploy to Nexus') {
            when {
                tag pattern: 'v[0-9]+[.][0-9]+[.][0-9]+', comparator: 'REGEXP'
                expression { fileExists("target/mcMMO${env.TAG_NAME.substring(1)}.jar") }
            }
            steps {
                configFileProvider([configFile(fileId: 'maven-settings-nexus', variable: 'MAVEN_SETTINGS')]) {
                    sh 'mvn -s "$MAVEN_SETTINGS" -V -B deploy -DskipTests'
                }
            }
        }

	}

	post {
		success {
			archiveArtifacts artifacts: 'target/mcMMO*.jar', fingerprint: true
		}
	}
}
