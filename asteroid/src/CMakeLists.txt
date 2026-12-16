find_package(Qt6 REQUIRED COMPONENTS Network Qml)

add_library(${CMAKE_PROJECT_NAME} main.cpp udpnet.cpp)

asteroid_app_qml_module(${CMAKE_PROJECT_NAME}
	main.qml
)

# UdpNet uses Q_OBJECT; make sure moc runs even if the Asteroid
# CMake settings ever stop enabling AUTOMOC globally.
set_target_properties(${CMAKE_PROJECT_NAME} PROPERTIES AUTOMOC ON)

target_link_libraries(
	${CMAKE_PROJECT_NAME}
	PUBLIC
		Asteroid::AsteroidApp6
		Qt6::Network
		Qt6::Qml
)

install(
	TARGETS ${CMAKE_PROJECT_NAME}
	DESTINATION ${CMAKE_INSTALL_LIBDIR}
)
