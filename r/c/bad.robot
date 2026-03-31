*** Settings ***
Documentation     Sikuli Library Demo
Library           SikuliXLibrary

*** Variables ***
${IMAGE_DIR}      ${CURDIR}

*** Test Cases ***
Click In Example 測試看看
	imagePath add    ${IMAGE_DIR}
    # Settings Set    MinSimilarity  ${0.3}
    Open TextEdit Windows

    #log    Step1: open TextEdit
    #app open     TextEdit
    #region wait  NewDoc
    #region click
    #region wait  TextEdit  1


*** Keywords ***
Open TextEdit Windows
	log    Step1: open foo
    region wait  login_ok
	region click

Input In TextEdit
    Input Text    notepad_workspace.png    Hello World
    Text Should Exist    Hello World
