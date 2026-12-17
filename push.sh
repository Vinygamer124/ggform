#!/bin/sh
# cần: git, gh (đã chạy gh auth login)
set -e
git init -b main
git add .
git commit -m "Form Smart"
gh repo create GoogleFormSmart --private --source . --push
