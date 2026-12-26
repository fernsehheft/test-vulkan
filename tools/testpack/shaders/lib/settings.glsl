#ifndef SETTINGS_INCLUDED
#define SETTINGS_INCLUDED
#define SHADOWS // Draws a shadow map
#define WAVING
//#define TINT
#define SHADOW_STRENGTH 0.6 // How dark shadows are [0.3 0.4 0.5 0.6 0.7 0.8]
/*
const int colortex0Format = RGBA16F;
const int colortex1Format = RGBA8;
const int colortex2Format = RGBA16;
const int colortex3Format = R11F_G11F_B10F;
const int colortex4Format = RGB16F;
const bool colortex3Clear = false;
*/
const float sunPathRotation = -30.0; // [-60.0 -30.0 0.0 30.0 60.0]
const int shadowMapResolution = 2048; // [1024 2048 4096]
const float shadowDistance = 96.0;
const bool shadowHardwareFiltering = true;
#endif
