*** Settings ***
Documentation     Turnkey::Prom_w_PushGW
Library           SikuliXLibrary

*** Variables ***
${IMAGE_DIR}      ${CURDIR}

*** Test Cases ***
Click In Prom
	imagePath add    ${IMAGE_DIR}
    # Settings Set    MinSimilarity  ${0.3}
    Switch On Prom_w_PushGW
    Switch Monitoring Services


*** Keywords ***
Switch On Prom_w_PushGW
    region wait  prom_01
	region click
	region click

    region wait  prom_02
	region click

Switch Monitoring Services
    region wait  prom_03
	region click
    region type    SikuliXJClass.Key.ENTER

    region wait  prom_04
	region click

    region wait  prom_05
	region click

    region wait  prom_06
	region click
