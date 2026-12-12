# Delete account update
Copy the three Java files into the matching paths of your existing project, replacing the older versions. The ZIP contains no real account data and no changes to Jenkinsfile, Dockerfile or pom.xml. It retains the same-origin registration fix.
- Log in with a test account. Select Delete account next to Log out.
- The confirmation page requires your current password and typing DELETE.
- Cancel returns to the dashboard without removing anything.
- Confirmation deletes the account and its expense file, signs out all its sessions, and shows a success page. Other accounts remain unchanged. A deleted username can be registered again with an empty expense list; old recovery codes are invalid.
- Deletion cannot be undone through the app. Test with a disposable account, not an account you want to keep. Existing backups, if any, are not changed by this app.
- Use the existing Docker volume, do not delete it.
