# Personal Expense Tracker — DevOps OEE
A Java 17 web app with a simple file-based expense store. Record an expense, view a transaction list, compute totals and see category totals. This is a local classroom demo; use fictional expenses, not private financial information. No login, database server or cloud subscription is needed.

## Tools and workflow
Eclipse (IDE), Git/GitHub (collaboration), Maven/JUnit (build and tests), Jenkins (CI/CD), Docker/Docker Hub (images and deployment). Eclipse is not counted as a standalone DevOps tool. The pipeline uses GitHub polling, Maven build/tests, image build, smoke test, image push, deployment and verification. Docker HEALTHCHECK continues checking the app every 30 seconds; Docker Desktop shows container health and logs. This is a local production-style deployment, not a public production service.

## 1. Prerequisites (Windows)
JDK 17 or newer, Eclipse with Maven support, Git, Jenkins, Docker Desktop, GitHub and Docker Hub accounts. Install/configure these first if not already present. Confirm in Command Prompt: java -version, git --version, mvn -version, docker version. Maven can instead be installed/configured in Jenkins and supplied via its named tool. Jenkins needs a Windows agent whose account can run Docker commands. Your college Experiment 11 explains this Windows-specific issue.

## 2. Import and run in Eclipse
Extract this ZIP. In Eclipse: File > Import > Maven > Existing Maven Projects > select the extracted personal-expense-tracker folder containing pom.xml > Finish. Run ExpenseApp.java as Java Application. Open http://localhost:8080/ (if Jenkins occupies port 8080, stop the local Java app and use Eclipse Run Configurations > Environment > PORT=8084, then visit http://localhost:8084). Test using fake amounts. Run ExpenseStoreTest.java as JUnit Test or right-click project > Run As > Maven build... > Goals: clean package. Stop the local Java app before deploying.

## 3. Genuine two-person GitHub collaboration
1. Member 1 creates a new empty GitHub repository named personal-expense-tracker and initializes the extracted project locally:
   git init
   git add .
   git commit -m "Create expense tracker and CI/CD project"
   git branch -M main
   git remote add origin https://github.com/YOUR_USERNAME/personal-expense-tracker.git
   git push -u origin main
2. In GitHub repo Settings > Collaborators, invite the actual teammate. They accept using their own account.
3. Member 2 clones the repository and creates a branch:
   git clone https://github.com/YOUR_USERNAME/personal-expense-tracker.git
   cd personal-expense-tracker
   git switch -c feature/category-tests
4. Member 2 independently makes a real change: add a useful boundary test (e.g. reject descriptions longer than 100 characters) to ExpenseStoreTest.java, or improve the UI labels and verify the result. Test it, commit it and push the branch:
   git add .
   git commit -m "Add expense description validation test"
   git push -u origin feature/category-tests
5. Member 2 opens a pull request to main. Member 1 reviews and merges it. Both use their actual accounts. Show the commits and merged pull request during the review. Do not make false commits in the other person's name; if one person did development, accurately describe that distribution.
6. Member 1 pulls the merged code: git pull origin main

## 4. Docker Hub
Create an expense-tracker repository on your Docker Hub account. For a classroom demo a public image is optional, with only non-sensitive source/binaries. The tracker does not package the data folder. Create a Docker Hub access token with permissions to push to this repository; do not put the token in Git or source files.
Edit the Jenkinsfile DOCKER_REPO value: replace YOUR_DOCKERHUB_USERNAME with your actual Docker Hub username (lowercase repository path). Commit and push.

## 5. Jenkins
- Open your Jenkins instance. Verify Git, Pipeline, Maven and Credentials Binding support and JUnit result publishing are installed.
- Manage Jenkins > Tools: create a Maven installation named exactly Maven. Use a valid JDK 17+ configured for the Jenkins agent.
- Manage Jenkins > Credentials: add Username with password; username = Docker Hub username, password = the Docker Hub token; ID exactly dockerhub-credentials.
- Ensure Jenkins can run docker version and docker info (Experiment 11). Start Docker Desktop. Reserve local port 8083 for the deployed app.
- Jenkins dashboard > New Item > Pipeline > name expense-tracker > OK.
- Pipeline > Definition: Pipeline script from SCM; SCM Git; repository URL: your GitHub repo; credentials if private; branch */main; script path Jenkinsfile. Save.
- Click Build Now one time to initialize the pipeline. Subsequent changes are detected by SCM polling roughly every two minutes (no webhook/tunnel required). If your lab specifically requires a webhook, use your Experiment 8 procedure on an approved Jenkins setup instead of polling.
- Check each stage and console output. If build/tests or smoke test fail, publishing/deployment will not occur. If publishing fails, deployment will not occur.
- Visit http://localhost:8083/ and http://localhost:8083/health on the Jenkins/Docker host. Docker health status appears after its startup and check interval.

## 6. Demonstration checklist
- Eclipse app and JUnit results.
- GitHub commits by both contributors and merged pull request.
- Jenkins successful pipeline stages and console output; JUnit report and archived JAR.
- Docker Hub build-number tag and latest tag.
- Docker Desktop running container and healthy status.
- Deployed app at localhost:8083 and health endpoint.
- Push a safe real change and show a new automated pipeline run.
- Optional failure demo in a PR/test branch or after temporarily changing a test expectation: Maven fails and prevents later stages. Restore the test afterward. Do not use real personal spending records.

Useful Windows commands:
  docker ps
  docker inspect --format "{{.State.Health.Status}}" expense-tracker
  docker logs expense-tracker
  docker volume ls

The named volume expense-data preserves added records between container replacements. The deploy stage intentionally replaces only the classroom container named expense-tracker, not the volume. The service is bound to localhost; do not expose it publicly without adding authentication and other production controls.
